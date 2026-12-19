package main

import (
	"context"
	"encoding/json"
	"maps"
	"net/http"
	"strings"
	"time"
	"unicode/utf8"
)

// fetchPairVerdict forwards the link token to the phone, which validates
// it and blocks on the approval card.
func (a *App) fetchPairVerdict(ctx context.Context, token, clientName string) (bool, string, error) {
	res, err := a.callPhoneRPC(ctx, "pairing_link", map[string]any{
		"token":       token,
		"client_name": clientName,
	})
	if err != nil {
		return false, "", err
	}
	var verdict struct {
		Approved bool   `json:"approved"`
		Error    string `json:"error"`
	}
	if err := json.Unmarshal(res, &verdict); err != nil {
		return false, "", err
	}
	return verdict.Approved, verdict.Error, nil
}

// Pairing link: the connection prompt the user pastes to their agent
// carries a one-time link (…/pair?t=<token>) instead of a device-flow
// verification page the user must click through. The agent opens the
// link, the phone shows an approval card, and only an explicit approval
// mints tokens — returned directly in this response so the agent can
// connect to /mcp with the bearer token. The link token itself is
// single-use and short-lived (minted and validated on the phone, burned
// on approval); the card is the real gate, so a leaked link still
// cannot pair without the user tapping approve.
func (a *App) handlePair(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	if r.Method != http.MethodGet && r.Method != http.MethodPost {
		writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"error": "method_not_allowed"})
		return
	}
	if a.isPaused() {
		writeJSON(w, http.StatusServiceUnavailable, map[string]any{
			"error":   "temporarily_unavailable",
			"message": pausedMessage,
		})
		return
	}
	token := strings.TrimSpace(r.URL.Query().Get("t"))
	if token == "" || len(token) > 128 {
		writeJSON(w, http.StatusBadRequest, map[string]any{
			"error":             "invalid_request",
			"error_description": "missing pairing token",
		})
		return
	}
	name := strings.ToValidUTF8(strings.TrimSpace(r.URL.Query().Get("name")), "")
	if len(name) > 64 {
		name = name[:64]
		for !utf8.ValidString(name) {
			name = name[:len(name)-1]
		}
	}
	if name == "" {
		name = "Agent"
	}

	// Blocks while the approval card is up on the phone.
	approved, verdictErr, err := a.pairVerdict(r.Context(), token, name)
	if err != nil {
		writeJSON(w, http.StatusBadGateway, map[string]any{
			"error":             "bridge_unavailable",
			"error_description": err.Error(),
		})
		return
	}
	if !approved {
		status := http.StatusForbidden
		code := "access_denied"
		if verdictErr == "invalid_token" {
			status = http.StatusUnauthorized
			code = "invalid_token"
		}
		writeJSON(w, status, map[string]any{
			"error":             code,
			"error_description": "Pairing was not approved on the phone. Ask the user for a fresh connection prompt.",
		})
		return
	}

	now := a.now()
	clientID := "pair_" + randomB64(12)
	a.mu.Lock()
	// Issuing tokens also purges expired records. Roll back both maps together.
	before := a.state
	a.state.Clients = maps.Clone(before.Clients)
	a.state.Tokens = maps.Clone(before.Tokens)
	a.state.Clients[clientID] = OAuthClient{
		ClientID:                clientID,
		ClientName:              name,
		GrantTypes:              []string{"refresh_token"},
		ResponseTypes:           []string{},
		TokenEndpointAuthMethod: "none",
		CreatedAt:               now.Unix(),
	}
	access, refresh := a.issueTokensLocked(clientID, scopeFull, now)
	saveErr := a.saveStateLocked()
	if saveErr != nil {
		a.state = before
	}
	a.mu.Unlock()
	if saveErr != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{
			"error":             "server_error",
			"error_description": "could not persist pairing",
		})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"mcp_url":       a.baseURL(r) + "/mcp",
		"access_token":  access,
		"refresh_token": refresh,
		"token_type":    "Bearer",
		"expires_in":    int64(accessTokenTTL / time.Second),
		"scope":         scopeFull,
	})
}
