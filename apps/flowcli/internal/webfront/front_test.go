package webfront

import (
	"bufio"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func site(t *testing.T) string {
	t.Helper()
	dir := t.TempDir()
	if err := os.MkdirAll(filepath.Join(dir, "assets"), 0o755); err != nil {
		t.Fatal(err)
	}
	for name, body := range map[string]string{"index.html": "<app>", "assets/a.js": "js", "favicon.ico": "ico"} {
		if err := os.WriteFile(filepath.Join(dir, name), []byte(body), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	return dir
}

func TestShouldServeTheAppAndProxyTheApi(t *testing.T) {
	api := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = io.WriteString(w, "api "+r.URL.Path+" host="+r.Host+" fwd="+r.Header.Get("X-Forwarded-Host")+" "+r.Header.Get("X-Forwarded-Proto"))
	}))
	defer api.Close()
	h, err := Handler(site(t), api.URL, nil)
	if err != nil {
		t.Fatal(err)
	}
	front := httptest.NewServer(h)
	defer front.Close()
	host := strings.TrimPrefix(front.URL, "http://")

	cases := []struct {
		path, want, cache string
		status            int
	}{
		{"/", "<app>", "no-cache", 200},
		{"/products/3/workflows", "<app>", "no-cache", 200},
		{"/favicon.ico", "ico", "no-cache", 200},
		{"/assets/a.js", "js", "immutable", 200},
		{"/assets/missing.js", "", "", 404},
		{"/../../etc/passwd", "<app>", "no-cache", 200},
		{"/api/v1/products", "api /api/v1/products host=" + host + " fwd=" + host + " http", "", 200},
		{"/v3/api-docs", "api /v3/api-docs", "", 200},
		{"/swagger-ui.html", "api /swagger-ui.html", "", 200},
		{"/swagger-ui/index.html", "api /swagger-ui/index.html", "", 200},
		{"/apiary", "<app>", "no-cache", 200},
		{"/actuator/health", "<app>", "no-cache", 200},
	}
	for _, c := range cases {
		resp, err := http.Get(front.URL + c.path)
		if err != nil {
			t.Fatal(err)
		}
		body, _ := io.ReadAll(resp.Body)
		resp.Body.Close()
		if resp.StatusCode != c.status {
			t.Errorf("%s: status %d, want %d", c.path, resp.StatusCode, c.status)
		}
		if !strings.Contains(string(body), c.want) {
			t.Errorf("%s: body %q, want %q", c.path, body, c.want)
		}
		if c.cache != "" && !strings.Contains(resp.Header.Get("Cache-Control"), c.cache) {
			t.Errorf("%s: Cache-Control %q", c.path, resp.Header.Get("Cache-Control"))
		}
	}
}

func TestShouldStreamServerSentEventsAsTheyArrive(t *testing.T) {
	release := make(chan struct{})
	api := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/event-stream")
		_, _ = io.WriteString(w, "data: first\n")
		w.(http.Flusher).Flush()
		<-release
	}))
	defer api.Close()
	defer close(release)
	h, _ := Handler(site(t), api.URL, nil)
	front := httptest.NewServer(h)
	defer front.Close()

	client := &http.Client{Timeout: 5 * time.Second}
	resp, err := client.Post(front.URL+"/api/v1/products/1/ask", "application/json", strings.NewReader("{}"))
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	line, err := bufio.NewReader(resp.Body).ReadString('\n')
	if err != nil || line != "data: first\n" {
		t.Fatalf("the first event must arrive while the answer is still open: %q %v", line, err)
	}
}

func TestShouldOnlyAnswerToLocalNames(t *testing.T) {
	h, _ := Handler(site(t), "http://127.0.0.1:1", []string{"flowark.test"})
	cases := map[string]int{"localhost:5173": 200, "127.0.0.1:5173": 200, "[::1]:5173": 200, "flowark.test": 200, "evil.example:5173": 421}
	for host, want := range cases {
		req := httptest.NewRequest(http.MethodGet, "/", nil)
		req.Host = host
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		if rec.Code != want {
			t.Errorf("Host %s: %d, want %d", host, rec.Code, want)
		}
	}
}
