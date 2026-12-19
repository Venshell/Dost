package main

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"
)

func TestRelayCancellationBeforeDispatch(t *testing.T) {
	session, disconnect := context.WithCancel(context.Background())
	defer disconnect()
	s := &relaySession{cancels: map[string]context.CancelFunc{}}
	req, finish := s.register(session, "a")
	if _, other := s.register(session, "a"); other != nil {
		t.Fatal("duplicate request replaced pending caller")
	}
	s.cancel("a")
	if req.Err() == nil {
		t.Fatal("lost immediate cancel")
	}
	s.serve(session, req, finish, relayEnvelope{ID: "a"})
	req, finish = s.register(session, "a")
	disconnect()
	if req.Err() == nil {
		t.Fatal("lost disconnect")
	}
	s.serve(session, req, finish, relayEnvelope{ID: "a"})
	if len(s.cancels) != 0 {
		t.Fatal("leaked registration")
	}
}

func TestRelayRetryDelay(t *testing.T) {
	var delay time.Duration
	for _, seconds := range []time.Duration{2, 4, 8, 16, 32, 60, 60} {
		delay = relayRetryDelay(delay, time.Second)
		if delay != seconds*time.Second {
			t.Fatalf("unexpected retry delay %v", delay)
		}
	}
	if relayRetryDelay(delay, time.Minute) != 2*time.Second {
		t.Fatal("stable connection did not reset retry delay")
	}
}

// Fake relay: accepts the phone socket, then pushes one agent request and
// collects the streamed response envelopes.
func TestRelayRoundTrip(t *testing.T) {
	app := newApp(t.TempDir(), "http://127.0.0.1:1/rpc", "secret")
	gotAuth := make(chan string, 1)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotAuth <- r.Header.Get("Authorization") + "|" + r.Header.Get("X-Pod-Device")
		ws, err := websocket.Accept(w, r, &websocket.AcceptOptions{InsecureSkipVerify: true})
		if err != nil {
			return
		}
		defer ws.Close(websocket.StatusNormalClosure, "")
		ctx := r.Context()
		req := relayEnvelope{
			Type: "req", ID: "1", Method: "POST", Path: "/mcp",
			Headers: map[string][]string{"Content-Type": {"application/json"}},
			Body:    base64.StdEncoding.EncodeToString([]byte(`{"jsonrpc":"2.0","id":1,"method":"tools/list"}`)),
		}
		data, _ := json.Marshal(req)
		if err := ws.Write(ctx, websocket.MessageText, data); err != nil {
			return
		}
		var status int
		var body strings.Builder
		for {
			_, raw, err := ws.Read(ctx)
			if err != nil {
				return
			}
			var env relayEnvelope
			if json.Unmarshal(raw, &env) != nil {
				continue
			}
			switch env.Type {
			case "resp_head":
				status = env.Status
				if !strings.Contains(env.Headers["Www-Authenticate"][0], "https://relay.example/pod/dev123") {
					t.Errorf("WWW-Authenticate not relay-based: %v", env.Headers)
				}
			case "resp_chunk":
				b, _ := base64.StdEncoding.DecodeString(env.Body)
				body.Write(b)
			case "resp_end":
				if status != http.StatusUnauthorized {
					t.Errorf("status = %d, want 401 (no OAuth token)", status)
				}
				if !strings.Contains(body.String(), "unauthorized") {
					t.Errorf("body = %q", body.String())
				}
				return
			}
		}
	}))
	defer srv.Close()

	cfg := relayConfig{
		base:     "https://relay.example/pod",
		wsURL:    "ws" + strings.TrimPrefix(srv.URL, "http") + "/_ws",
		deviceID: "dev123",
		key:      "test-device-key-0123456789",
	}
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	go func() { _, _ = app.relaySession(ctx, cfg) }()
	select {
	case auth := <-gotAuth:
		if auth != "Bearer test-device-key-0123456789|dev123" {
			t.Errorf("dial auth = %q", auth)
		}
	case <-ctx.Done():
		t.Fatal("phone never dialed relay")
	}
	// Give the round trip a moment, then end the session.
	time.Sleep(500 * time.Millisecond)
}

func TestRelayConfigFromEnv(t *testing.T) {
	t.Setenv("RELAY_ENABLED", "1")
	t.Setenv("RELAY_BASE", "https://api.example.top/pod/")
	t.Setenv("RELAY_DEVICE_ID", "abc123")
	t.Setenv("RELAY_DEVICE_KEY", "012345678901234567890123")
	cfg, ok := relayConfigFromEnv()
	if !ok {
		t.Fatal("config rejected")
	}
	if cfg.wsURL != "wss://api.example.top/pod/_ws" {
		t.Errorf("wsURL = %s", cfg.wsURL)
	}
	if cfg.publicBase() != "https://api.example.top/pod/abc123" {
		t.Errorf("publicBase = %s", cfg.publicBase())
	}
	t.Setenv("RELAY_DEVICE_KEY", "short")
	if _, ok := relayConfigFromEnv(); ok {
		t.Error("short key accepted")
	}
	t.Setenv("RELAY_DEVICE_KEY", "012345678901234567890123")
	// Plain http/ws would expose tokens and screen data on the relay
	// hop; both spellings are refused, never downgraded to (S-H8).
	for _, base := range []string{"http://api.example.top/pod", "ws://api.example.top/pod"} {
		t.Setenv("RELAY_BASE", base)
		if _, ok := relayConfigFromEnv(); ok {
			t.Errorf("cleartext relay base %q accepted", base)
		}
	}
	// wss:// is the socket spelling of the same endpoint; the public
	// base agents see stays https.
	t.Setenv("RELAY_BASE", "wss://api.example.top/pod")
	cfg, ok = relayConfigFromEnv()
	if !ok {
		t.Fatal("wss relay base rejected")
	}
	if cfg.base != "https://api.example.top/pod" || cfg.wsURL != "wss://api.example.top/pod/_ws" {
		t.Errorf("wss base normalized to base=%s wsURL=%s", cfg.base, cfg.wsURL)
	}
}
