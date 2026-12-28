// Package webfront is the web server of a Flowark that runs as programs on this machine: it serves the built web app and passes
// the API paths on, so the browser sees one address. It does what apps/flowark-web/nginx.conf.template does in the containers.
package webfront

import (
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
)

var apiPaths = regexp.MustCompile(`^/(api|v3/api-docs|swagger-ui)(/|\.html$|$)`)

// Handler serves dir with a fallback to index.html (the app has its own routes) and proxies the API paths to apiURL. Only requests
// for localhost, the loopback addresses and the extra host names are answered, so another site cannot reach Flowark through a name
// it points at this machine.
func Handler(dir, apiURL string, extraHosts []string) (http.Handler, error) {
	target, err := url.Parse(apiURL)
	if err != nil || target.Host == "" {
		return nil, fmt.Errorf("%q is not the address of the API", apiURL)
	}
	proxy := &httputil.ReverseProxy{
		Rewrite: func(pr *httputil.ProxyRequest) {
			pr.SetURL(target)
			pr.SetXForwarded()
			pr.Out.Host = pr.In.Host
		},
		FlushInterval: -1, // never buffer: Ask streams server-sent events
	}
	allowed := map[string]bool{"localhost": true, "127.0.0.1": true, "::1": true}
	for _, h := range extraHosts {
		if h != "" {
			allowed[strings.ToLower(h)] = true
		}
	}
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		host := r.Host
		if h, _, err := net.SplitHostPort(host); err == nil {
			host = h
		}
		if !allowed[strings.ToLower(strings.Trim(host, "[]"))] {
			http.Error(w, "Flowark answers on localhost only.", http.StatusMisdirectedRequest)
			return
		}
		if apiPaths.MatchString(r.URL.Path) {
			proxy.ServeHTTP(w, r)
			return
		}
		serveFile(w, r, dir)
	}), nil
}

func serveFile(w http.ResponseWriter, r *http.Request, dir string) {
	clean := path.Clean("/" + r.URL.Path) // cannot climb above dir
	file := filepath.Join(dir, filepath.FromSlash(clean))
	info, err := os.Stat(file)
	found := err == nil && !info.IsDir()
	if strings.HasPrefix(clean, "/assets/") {
		if !found {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
	} else {
		w.Header().Set("Cache-Control", "no-cache")
		if !found {
			file = filepath.Join(dir, "index.html")
		}
	}
	f, err := os.Open(file)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		http.NotFound(w, r)
		return
	}
	// not http.ServeFile: it redirects /index.html and refuses dot segments
	http.ServeContent(w, r, st.Name(), st.ModTime(), f)
}

// Serve listens on the loopback addresses only (both, because localhost can mean either) until the process is stopped.
func Serve(port int, h http.Handler) error {
	srv := &http.Server{Handler: h, ReadHeaderTimeout: 10 * time.Second}
	v4, err := net.Listen("tcp", "127.0.0.1:"+strconv.Itoa(port))
	if err != nil {
		return err
	}
	errs := make(chan error, 2)
	go func() { errs <- srv.Serve(v4) }()
	if v6, err := net.Listen("tcp", "[::1]:"+strconv.Itoa(port)); err == nil { // a machine without IPv6 keeps IPv4 only
		go func() { errs <- srv.Serve(v6) }()
	}
	if err := <-errs; !errors.Is(err, http.ErrServerClosed) {
		return err
	}
	return nil
}
