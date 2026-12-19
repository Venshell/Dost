package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/url"
	"strings"
	"testing"
)

func TestPairFailedSaveRollsBackAndPreservesUTF8(t *testing.T) {
	app, _, srv := newTestApp(t)
	app.stateReadOnly = true
	app.pairVerdict = func(_ context.Context, token, name string) (bool, string, error) {
		if name != strings.Repeat("测", 21) {
			t.Errorf("unexpected truncated name %q", name)
		}
		return true, "", nil
	}
	resp, err := http.Get(srv.URL + "/pair?t=token&name=" + url.QueryEscape(strings.Repeat("测", 22)))
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	app.mu.Lock()
	defer app.mu.Unlock()
	if resp.StatusCode != http.StatusInternalServerError || len(app.state.Clients) != 0 || len(app.state.Tokens) != 0 {
		t.Fatalf("status=%d, clients=%d, tokens=%d", resp.StatusCode, len(app.state.Clients), len(app.state.Tokens))
	}
}

func TestPairLinkApprovedMintsTokens(t *testing.T) {
	app, _, srv := newTestApp(t)
	app.pairVerdict = func(_ context.Context, token, name string) (bool, string, error) {
		if token != "good-token" {
			return false, "invalid_token", nil
		}
		return true, "", nil
	}

	resp, err := http.Get(srv.URL + "/pair?t=good-token&name=TestAgent")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("pair: status %d", resp.StatusCode)
	}
	var out struct {
		MCPURL      string `json:"mcp_url"`
		AccessToken string `json:"access_token"`
		Scope       string `json:"scope"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&out); err != nil {
		t.Fatal(err)
	}
	if out.AccessToken == "" || out.MCPURL == "" || out.Scope != scopeFull {
		t.Fatalf("pair: incomplete answer %+v", out)
	}

	// The minted token authenticates against /mcp.
	req, _ := http.NewRequest(http.MethodPost, srv.URL+"/mcp", nil)
	req.Header.Set("Authorization", "Bearer "+out.AccessToken)
	if _, ok := app.authenticateBearer(req); !ok {
		t.Fatal("minted token does not authenticate")
	}
}

func TestPairLinkDeniedAndInvalid(t *testing.T) {
	app, _, srv := newTestApp(t)
	app.pairVerdict = func(_ context.Context, token, name string) (bool, string, error) {
		if token == "good-token" {
			return false, "denied", nil
		}
		return false, "invalid_token", nil
	}
	for path, want := range map[string]int{
		"/pair?t=good-token": http.StatusForbidden,
		"/pair?t=bad-token":  http.StatusUnauthorized,
		"/pair":              http.StatusBadRequest,
	} {
		resp, err := http.Get(srv.URL + path)
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		if resp.StatusCode != want {
			t.Fatalf("%s: status %d, want %d", path, resp.StatusCode, want)
		}
	}
}
