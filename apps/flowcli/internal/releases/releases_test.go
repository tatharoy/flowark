package releases

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"testing"
)

const version = "9.8.7"

type files map[string][]byte

func release() files {
	return files{
		JarName(version):                       []byte("JAR"),
		WebName(version):                       []byte("WEB"),
		"flowark_agent-9.8.7-py3-none-any.whl": []byte("WHEEL"),
		RequirementsName(version):              []byte("REQS"),
		"flowcli_9.8.7_linux_amd64.tar.gz":     []byte("not wanted"),
	}
}

func (f files) sums() []byte {
	var names []string
	for n := range f {
		if n != "SHA256SUMS" {
			names = append(names, n)
		}
	}
	sort.Strings(names)
	var b strings.Builder
	for _, n := range names {
		h := sha256.Sum256(f[n])
		fmt.Fprintf(&b, "%s *%s\n", hex.EncodeToString(h[:]), n)
	}
	return []byte(b.String())
}

// mirror serves a folder of release files; hits counts the requests by file name.
func mirror(t *testing.T, f files) (*httptest.Server, map[string]int) {
	t.Helper()
	if _, ok := f["SHA256SUMS"]; !ok {
		f["SHA256SUMS"] = f.sums()
	}
	hits := map[string]int{}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		name := strings.TrimPrefix(r.URL.Path, "/")
		hits[name]++
		data, ok := f[name]
		if !ok {
			http.NotFound(w, r)
			return
		}
		_, _ = w.Write(data)
	}))
	t.Cleanup(srv.Close)
	return srv, hits
}

func TestShouldDownloadAndVerifyFromAMirrorFolderAndNotAgain(t *testing.T) {
	srv, hits := mirror(t, release())
	dir := t.TempDir()
	s := &Source{BaseURL: srv.URL + "/"}
	got, err := s.Download(version, dir, true)
	if err != nil {
		t.Fatal(err)
	}
	for path, want := range map[string]string{got.Jar: "JAR", got.Web: "WEB", got.Wheel: "WHEEL", got.Requirements: "REQS"} {
		if data, _ := os.ReadFile(path); string(data) != want {
			t.Errorf("%s = %q", path, data)
		}
	}
	if hits["flowcli_9.8.7_linux_amd64.tar.gz"] != 0 {
		t.Error("only what runs Flowark is downloaded")
	}
	if _, ok := Present(dir, version, true); !ok {
		t.Error("present")
	}
	for k := range hits {
		delete(hits, k)
	}
	if _, err := s.Download(version, dir, true); err != nil {
		t.Fatal(err)
	}
	if len(hits) != 0 {
		t.Errorf("verified files are not asked for again: %v", hits)
	}
	// a damaged file is downloaded again, the good ones are not
	_ = os.WriteFile(got.Web, []byte("damaged"), 0o600)
	if _, err := s.Download(version, dir, true); err != nil {
		t.Fatal(err)
	}
	if hits[WebName(version)] != 1 || hits[JarName(version)] != 0 {
		t.Errorf("%v", hits)
	}
}

func TestShouldNotNeedTheAgentWithoutAIAssist(t *testing.T) {
	f := release()
	delete(f, RequirementsName(version))
	delete(f, "flowark_agent-9.8.7-py3-none-any.whl")
	srv, _ := mirror(t, f)
	dir := t.TempDir()
	if _, err := (&Source{BaseURL: srv.URL}).Download(version, dir, false); err != nil {
		t.Fatal(err)
	}
	if _, ok := Present(dir, version, true); ok {
		t.Error("the agent is not there")
	}
}

func TestShouldRefuseAMismatchAndAMissingEntry(t *testing.T) {
	cases := map[string]struct {
		change func(files)
		want   string
	}{
		"mismatch": {func(f files) { f["SHA256SUMS"] = f.sums(); f[JarName(version)] = []byte("evil") }, "checksum"},
		"missing entry": {func(f files) {
			data := f[WebName(version)]
			delete(f, WebName(version))
			f["SHA256SUMS"] = f.sums()
			f[WebName(version)] = data
		}, "has no " + WebName(version)},
		"no requirements": {func(f files) { delete(f, RequirementsName(version)) }, "requirements"},
		"no wheel":        {func(f files) { delete(f, "flowark_agent-9.8.7-py3-none-any.whl") }, "wheel"},
		"no such release": {func(f files) { f["SHA256SUMS"] = nil; delete(f, "SHA256SUMS"); f["SHA256SUMS"] = []byte("") }, "has no"},
	}
	for name, c := range cases {
		t.Run(name, func(t *testing.T) {
			f := release()
			c.change(f)
			srv, _ := mirror(t, f)
			dir := t.TempDir()
			_, err := (&Source{BaseURL: srv.URL}).Download(version, dir, true)
			if err == nil || !strings.Contains(err.Error(), c.want) {
				t.Fatalf("err = %v, want %q", err, c.want)
			}
			if _, ok := Present(dir, version, true); ok {
				t.Error("not usable")
			}
			if name == "mismatch" {
				if _, e := os.Stat(filepath.Join(dir, JarName(version))); e == nil {
					t.Error("a file that does not match is not kept")
				}
			}
			if left, _ := filepath.Glob(filepath.Join(dir, "*.part*")); len(left) != 0 {
				t.Errorf("%v", left)
			}
		})
	}
}

func TestShouldFollowTheLatestReleaseOfAPublicRepository(t *testing.T) {
	f := release()
	f["SHA256SUMS"] = f.sums()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/o/r/releases/latest" {
			http.Redirect(w, r, "/o/r/releases/tag/v9.8.7", http.StatusFound)
			return
		}
		if data, ok := f[strings.TrimPrefix(r.URL.Path, "/o/r/releases/download/v9.8.7/")]; ok {
			_, _ = w.Write(data)
			return
		}
		http.NotFound(w, r)
	}))
	defer srv.Close()
	s := &Source{Repo: "o/r", WebURL: srv.URL}
	v, err := s.Latest()
	if err != nil || v != version {
		t.Fatalf("%q %v", v, err)
	}
	if _, err := s.Download(v, t.TempDir(), true); err != nil {
		t.Fatal(err)
	}
	s.Repo = "o/private"
	if _, err := s.Latest(); err == nil || !strings.Contains(err.Error(), "GITHUB_TOKEN") {
		t.Errorf("err = %v", err)
	}
	if _, err := s.Download(version, t.TempDir(), true); err == nil || !strings.Contains(err.Error(), "GITHUB_TOKEN") {
		t.Errorf("err = %v", err)
	}
}

func TestShouldNeedTheVersionWithAMirror(t *testing.T) {
	if _, err := (&Source{BaseURL: "http://127.0.0.1:1"}).Latest(); err == nil || !strings.Contains(err.Error(), "version") {
		t.Errorf("err = %v", err)
	}
}

func TestShouldRefuseAVersionThatIsNotOne(t *testing.T) {
	for _, v := range []string{"", "latest", "../x", "1.0", "1.0.0/..", `1.0.0\x`} {
		if _, err := (&Source{BaseURL: "http://127.0.0.1:1"}).Download(v, t.TempDir(), false); err == nil {
			t.Errorf("%q accepted", v)
		}
	}
}

// private is a fake GitHub API: assets are fetched by id and redirected to another host, which must not see the token.
func TestShouldUseTheTokenOnlyWithTheAPIAndNeverAtTheRedirectTarget(t *testing.T) {
	f := release()
	f["SHA256SUMS"] = f.sums()
	var storeAuth []string
	store := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		storeAuth = append(storeAuth, r.Header.Get("Authorization"))
		_, _ = w.Write(f[strings.TrimPrefix(r.URL.Path, "/blob/")])
	}))
	defer store.Close()
	// "localhost" and "127.0.0.1" are different hosts to the client, as GitHub and its storage are
	storeURL := strings.Replace(store.URL, "127.0.0.1", "localhost", 1)
	var names []string
	for n := range f {
		names = append(names, n)
	}
	sort.Strings(names)
	var api *httptest.Server
	api = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer tok-secret" {
			http.NotFound(w, r)
			return
		}
		if r.URL.Path == "/repos/o/r/releases/tags/v9.8.7" || r.URL.Path == "/repos/o/r/releases/latest" {
			var assets []map[string]any
			for i, n := range names {
				assets = append(assets, map[string]any{"name": n, "url": fmt.Sprintf("%s/repos/o/r/releases/assets/%d", api.URL, i)})
			}
			_ = json.NewEncoder(w).Encode(map[string]any{"tag_name": "v9.8.7", "assets": assets})
			return
		}
		var i int
		if _, err := fmt.Sscanf(r.URL.Path, "/repos/o/r/releases/assets/%d", &i); err != nil || r.Header.Get("Accept") != "application/octet-stream" {
			http.NotFound(w, r)
			return
		}
		http.Redirect(w, r, storeURL+"/blob/"+names[i], http.StatusFound)
	}))
	defer api.Close()
	out := &bytes.Buffer{}
	dir := t.TempDir()
	s := &Source{Repo: "o/r", APIURL: api.URL, Token: "tok-secret", Out: out}
	v, err := s.Latest()
	if err != nil || v != version {
		t.Fatalf("%q %v", v, err)
	}
	if _, err := s.Download(v, dir, true); err != nil {
		t.Fatal(err)
	}
	if len(storeAuth) == 0 {
		t.Fatal("the redirect was not followed")
	}
	for _, a := range storeAuth {
		if a != "" {
			t.Error("the token reached the redirect target")
		}
	}
	if strings.Contains(out.String(), "tok-secret") {
		t.Error("the token was printed")
	}
	entries, _ := os.ReadDir(dir)
	for _, e := range entries {
		if data, _ := os.ReadFile(filepath.Join(dir, e.Name())); strings.Contains(string(data), "tok-secret") {
			t.Error("the token was stored")
		}
	}
	s.Token = "wrong"
	_, err = s.Download(version, t.TempDir(), true)
	if err == nil || !strings.Contains(err.Error(), "not be allowed") || strings.Contains(err.Error(), "wrong-") {
		t.Errorf("err = %v", err)
	}
}

func TestShouldUnpackTheWebAppAndRejectPathsThatEscape(t *testing.T) {
	archive := func(entries ...*tar.Header) string {
		var buf bytes.Buffer
		gz := gzip.NewWriter(&buf)
		tw := tar.NewWriter(gz)
		for _, h := range entries {
			if h.Typeflag == tar.TypeReg {
				h.Size = 2
			}
			if err := tw.WriteHeader(h); err != nil {
				t.Fatal(err)
			}
			if h.Typeflag == tar.TypeReg {
				_, _ = tw.Write([]byte("ok"))
			}
		}
		_ = tw.Close()
		_ = gz.Close()
		p := filepath.Join(t.TempDir(), "w.tar.gz")
		_ = os.WriteFile(p, buf.Bytes(), 0o600)
		return p
	}
	file := func(n string) *tar.Header { return &tar.Header{Name: n, Typeflag: tar.TypeReg, Mode: 0o644} }
	root := t.TempDir()
	dest := filepath.Join(root, "web")
	good := archive(&tar.Header{Name: "./", Typeflag: tar.TypeDir}, &tar.Header{Name: "./assets/", Typeflag: tar.TypeDir},
		file("./index.html"), file("./assets/a.js"))
	if err := Unpack(good, dest); err != nil {
		t.Fatal(err)
	}
	if data, _ := os.ReadFile(filepath.Join(dest, "assets", "a.js")); string(data) != "ok" {
		t.Error("not unpacked")
	}
	for name, h := range map[string]*tar.Header{
		"parent":   file("../escape"),
		"deep":     file("a/../../escape"),
		"absolute": file("/etc/escape"),
		"symlink":  {Name: "l", Typeflag: tar.TypeSymlink, Linkname: "../x"},
		"hardlink": {Name: "l", Typeflag: tar.TypeLink, Linkname: "index.html"},
	} {
		if err := Unpack(archive(file("index.html"), h), filepath.Join(root, name)); err == nil {
			t.Errorf("%s accepted", name)
		}
		if _, err := os.Stat(filepath.Join(root, name)); err == nil {
			t.Errorf("%s: a partly unpacked folder is left", name)
		}
	}
	if _, err := os.Stat(filepath.Join(root, "escape")); err == nil {
		t.Error("escaped")
	}
}

func TestShouldUseTheSameFileNamesAsTheReleaseWorkflow(t *testing.T) {
	data, err := os.ReadFile(filepath.Join("..", "..", "..", "..", ".github", "workflows", "release.yml"))
	if err != nil {
		t.Fatal(err)
	}
	workflow := string(data)
	for _, want := range []string{
		`"dist-release/` + JarName("$VERSION") + `"`,
		`"dist-release/` + WebName("$VERSION") + `"`,
		`uv export --frozen --no-dev --no-emit-project --extra anthropic --format requirements-txt -o "dist/` + RequirementsName("$VERSION") + `"`,
		`cp apps/flowark-agent/dist/*.whl apps/flowark-agent/dist/*-requirements.txt dist-release/`,
		`sha256sum -- * > SHA256SUMS`,
		`${VERSION/-main./.dev}`,
	} {
		if !strings.Contains(workflow, want) {
			t.Errorf("release.yml lacks %q", want)
		}
	}
}
