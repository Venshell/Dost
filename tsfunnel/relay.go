package main

// Custom relay transport (fork-only): the phone dials out over WebSocket to
// a user-run relay (e.g. https://api.example.top/pod) and serves the exact
// same HTTP handler Funnel serves, so OAuth, pause and the sensitive-app
// guard are unchanged. The relay is transport only; the device key
// authenticates the phone to the relay, and agents still need a paired
// OAuth token, checked in handleMCP exactly as on the Funnel path.

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"io"
	"log"
	"net/http"
	"net/url"
	"os"
	"strings"
	"sync"
	"time"

	"github.com/coder/websocket"
)

type relayEnvelope struct {
	Type    string              `json:"type"`
	ID      string              `json:"id,omitempty"`
	Method  string              `json:"method,omitempty"`
	Path    string              `json:"path,omitempty"`
	Query   string              `json:"query,omitempty"`
	Status  int                 `json:"status,omitempty"`
	Headers map[string][]string `json:"headers,omitempty"`
	Body    string              `json:"body,omitempty"`
}

type relayConfig struct {
	base     string // public base, e.g. https://api.example.top/pod
	wsURL    string
	deviceID string
	key      string
}

func relayConfigFromEnv() (relayConfig, bool) {
	if os.Getenv("RELAY_ENABLED") != "1" {
		return relayConfig{}, false
	}
	base := strings.TrimSuffix(strings.TrimSpace(os.Getenv("RELAY_BASE")), "/")
	id := strings.TrimSpace(os.Getenv("RELAY_DEVICE_ID"))
	key := os.Getenv("RELAY_DEVICE_KEY")
	u, err := url.Parse(base)
	if err != nil || u.Host == "" || id == "" || len(key) < 24 {
		emit("RELAY_ERROR=invalid relay configuration")
		return relayConfig{}, false
	}
	// Plain http/ws is refused outright (audit S-H8): the relay carries
	// OAuth bearer tokens, pairing codes, screenshots and shell
	// commands, and the device key rides in the dial header, so a
	// cleartext hop would hand all of it to anyone on the path. The
	// base is the public https URL agents see; wss:// is accepted and
	// normalized to it, and the socket always dials wss.
	switch u.Scheme {
	case "https":
	case "wss":
		httpsBase := *u
		httpsBase.Scheme = "https"
		base = strings.TrimSuffix(httpsBase.String(), "/")
	case "http", "ws":
		emit("RELAY_ERROR=relay base must use https (wss); plain http/ws is refused")
		return relayConfig{}, false
	default:
		emit("RELAY_ERROR=invalid relay configuration")
		return relayConfig{}, false
	}
	ws := *u
	ws.Scheme = "wss"
	ws.Path = strings.TrimSuffix(u.Path, "/") + "/_ws"
	return relayConfig{base: base, wsURL: ws.String(), deviceID: id, key: key}, true
}

// publicBase is what OAuth metadata advertises for relay requests.
func (c relayConfig) publicBase() string { return c.base + "/" + c.deviceID }

type relayBaseKey struct{}

// baseURLFor returns the per-request public base (relay) when present.
func baseURLFor(r *http.Request) string {
	if r != nil {
		if v, ok := r.Context().Value(relayBaseKey{}).(string); ok && v != "" {
			return v
		}
	}
	return ""
}

func relayRetryDelay(previous, connected time.Duration) time.Duration {
	// A full heartbeat interval distinguishes a stable link from a flapping one.
	if previous == 0 || connected >= 30*time.Second {
		return 2 * time.Second
	}
	return min(previous*2, 60*time.Second)
}

func (a *App) runRelay(ctx context.Context, cfg relayConfig) {
	var backoff time.Duration
	for {
		connected, err := a.relaySession(ctx, cfg)
		backoff = relayRetryDelay(backoff, connected)
		if ctx.Err() != nil {
			return
		}
		// Never log the key or the full URL path beyond the host.
		log.Printf("[relay] disconnected: %v", err)
		emit("RELAY_DISCONNECTED")
		select {
		case <-ctx.Done():
			return
		case <-time.After(backoff):
		}
	}
}

func (a *App) relaySession(ctx context.Context, cfg relayConfig) (time.Duration, error) {
	dialCtx, cancel := context.WithTimeout(ctx, 30*time.Second)
	ws, _, err := websocket.Dial(dialCtx, cfg.wsURL, &websocket.DialOptions{
		HTTPHeader: http.Header{
			"Authorization": {"Bearer " + cfg.key},
			"X-Pod-Device":  {cfg.deviceID},
		},
	})
	cancel()
	if err != nil {
		return 0, err
	}
	connectedAt := time.Now()
	defer ws.Close(websocket.StatusNormalClosure, "")
	ctx, endSession := context.WithCancel(ctx)
	defer endSession()
	ws.SetReadLimit(16 << 20)
	emit("RELAY_CONNECTED=%s", cfg.publicBase())
	log.Printf("[relay] connected, public base %s", cfg.publicBase())

	sess := &relaySession{app: a, cfg: cfg, ws: ws, cancels: map[string]context.CancelFunc{}}
	go func() {
		t := time.NewTicker(30 * time.Second)
		defer t.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-t.C:
				pctx, c := context.WithTimeout(ctx, 10*time.Second)
				err := ws.Ping(pctx)
				c()
				if err != nil {
					_ = ws.Close(websocket.StatusAbnormalClosure, "")
					return
				}
			}
		}
	}()
	for {
		_, data, err := ws.Read(ctx)
		if err != nil {
			return time.Since(connectedAt), err
		}
		var env relayEnvelope
		if json.Unmarshal(data, &env) != nil {
			continue
		}
		switch env.Type {
		case "req":
			if reqCtx, finish := sess.register(ctx, env.ID); finish != nil {
				go sess.serve(ctx, reqCtx, finish, env)
			}
		case "cancel":
			sess.cancel(env.ID)
		}
	}
}

type relaySession struct {
	app     *App
	cfg     relayConfig
	ws      *websocket.Conn
	writeMu sync.Mutex
	mu      sync.Mutex
	cancels map[string]context.CancelFunc
}

func (s *relaySession) send(ctx context.Context, env relayEnvelope) error {
	if err := ctx.Err(); err != nil {
		return err
	}
	data, err := json.Marshal(env)
	if err != nil {
		return err
	}
	s.writeMu.Lock()
	defer s.writeMu.Unlock()
	if err := ctx.Err(); err != nil {
		return err
	}
	// Once a frame starts, finish it even if the caller cancels. A canceled
	// websocket write closes the shared socket for every other request.
	wctx, cancel := context.WithTimeout(context.WithoutCancel(ctx), 30*time.Second)
	defer cancel()
	return s.ws.Write(wctx, websocket.MessageText, data)
}

func (s *relaySession) cancel(id string) {
	s.mu.Lock()
	c := s.cancels[id]
	s.mu.Unlock()
	if c != nil {
		c()
	}
}

// Register before reading another frame so an immediate cancel cannot be lost.
func (s *relaySession) register(parent context.Context, id string) (context.Context, func()) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.cancels[id] != nil {
		return nil, nil
	}
	ctx, cancel := context.WithCancel(parent)
	s.cancels[id] = cancel
	return ctx, func() {
		cancel()
		s.mu.Lock()
		delete(s.cancels, id)
		s.mu.Unlock()
	}
}

// relayResponseWriter streams status/headers/body back over the socket.
type relayResponseWriter struct {
	sess   *relaySession
	ctx    context.Context
	id     string
	header http.Header
	wrote  bool
}

func (w *relayResponseWriter) Header() http.Header { return w.header }

func (w *relayResponseWriter) WriteHeader(status int) {
	if w.wrote {
		return
	}
	w.wrote = true
	headers := map[string][]string{}
	for k, vs := range w.header {
		headers[k] = append([]string{}, vs...)
	}
	_ = w.sess.send(w.ctx, relayEnvelope{Type: "resp_head", ID: w.id, Status: status, Headers: headers})
}

func (w *relayResponseWriter) Write(p []byte) (int, error) {
	if !w.wrote {
		w.WriteHeader(http.StatusOK)
	}
	total := len(p)
	for len(p) > 0 {
		n := min(len(p), 32<<10)
		if err := w.sess.send(w.ctx, relayEnvelope{
			Type: "resp_chunk", ID: w.id,
			Body: base64.StdEncoding.EncodeToString(p[:n]),
		}); err != nil {
			return 0, err
		}
		p = p[n:]
	}
	return total, nil
}

func (w *relayResponseWriter) Flush() {
	if !w.wrote {
		w.WriteHeader(http.StatusOK)
	}
}

func (s *relaySession) serve(parent, ctx context.Context, finish func(), env relayEnvelope) {
	defer finish()
	if ctx.Err() != nil {
		return
	}

	body, err := base64.StdEncoding.DecodeString(env.Body)
	if err != nil {
		_ = s.send(ctx, relayEnvelope{Type: "resp_err", ID: env.ID})
		return
	}
	path := env.Path
	if path == "" {
		path = "/"
	}
	u := &url.URL{Path: path, RawQuery: env.Query}
	req, err := http.NewRequestWithContext(ctx, env.Method, u.String(), bytes.NewReader(body))
	if err != nil {
		_ = s.send(ctx, relayEnvelope{Type: "resp_err", ID: env.ID})
		return
	}
	for k, vs := range env.Headers {
		// The relay strips its own headers; strip again so a relay can
		// never inject a device header into the app handler.
		if strings.EqualFold(k, "X-Pod-Device") {
			continue
		}
		for _, v := range vs {
			req.Header.Add(k, v)
		}
	}
	req.ContentLength = int64(len(body))
	req.Body = io.NopCloser(bytes.NewReader(body))
	if bu, err := url.Parse(s.cfg.base); err == nil {
		req.Host = bu.Host
	}
	req = req.WithContext(context.WithValue(ctx, relayBaseKey{}, s.cfg.publicBase()))

	rw := &relayResponseWriter{sess: s, ctx: ctx, id: env.ID, header: http.Header{}}
	if ctx.Err() != nil {
		return
	}
	s.app.ServeHTTP(rw, req)
	if !rw.wrote {
		rw.WriteHeader(http.StatusOK)
	}
	_ = s.send(parent, relayEnvelope{Type: "resp_end", ID: env.ID})
}
