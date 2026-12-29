package processes

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/releases"
)

// releaseServer is a mirror folder with the files of one release.
func releaseServer(t *testing.T, version string) *httptest.Server {
	t.Helper()
	var web bytes.Buffer
	gz := gzip.NewWriter(&web)
	tw := tar.NewWriter(gz)
	_ = tw.WriteHeader(&tar.Header{Name: "./index.html", Typeflag: tar.TypeReg, Size: 5, Mode: 0o644})
	_, _ = tw.Write([]byte("<app>"))
	_ = tw.Close()
	_ = gz.Close()
	files := map[string][]byte{
		releases.JarName(version):                        []byte("JAR"),
		releases.WebName(version):                        web.Bytes(),
		"flowark_agent-" + version + "-py3-none-any.whl": []byte("WHEEL"),
		releases.RequirementsName(version):               []byte("REQS"),
	}
	var sums strings.Builder
	for n, d := range files {
		h := sha256.Sum256(d)
		fmt.Fprintf(&sums, "%s  %s\n", hex.EncodeToString(h[:]), n)
	}
	files["SHA256SUMS"] = []byte(sums.String())
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if d, ok := files[strings.TrimPrefix(r.URL.Path, "/")]; ok {
			_, _ = w.Write(d)
			return
		}
		http.NotFound(w, r)
	}))
	t.Cleanup(srv.Close)
	return srv
}

type venvBuilder struct {
	builds []build
	fail   string
}

func (f *venvBuilder) RunLogged(dir string, env []string, log string, argv []string) error {
	f.builds = append(f.builds, build{dir, argv, env})
	_ = os.WriteFile(log, []byte("uv: boom\n"), 0o600)
	line := strings.Join(argv, " ")
	if f.fail != "" && strings.Contains(line, f.fail) {
		return fmt.Errorf("exit status 1")
	}
	if len(argv) > 1 && argv[1] == "venv" {
		python := venvPython(argv[len(argv)-1])
		_ = os.MkdirAll(filepath.Dir(python), 0o755)
		return os.WriteFile(python, []byte("py"), 0o700)
	}
	return nil
}

func releaseProject(t *testing.T) (*Project, *venvBuilder, *fakeProcs, Spec, *httptest.Server) {
	t.Helper()
	p, _, procs, s := project(t)
	b := &venvBuilder{}
	srv := releaseServer(t, "0.0.1")
	p.Builder, p.Releases = b, filepath.Join(filepath.Dir(p.Dir), "releases")
	p.NewSource = func(base string) *releases.Source { return &releases.Source{BaseURL: base} }
	p.SetSource("")
	p.UseRelease("0.0.1", srv.URL)
	s.Tools.Node = ""
	return p, b, procs, s, srv
}

func TestShouldInstallAReleaseAndRunItFromItsFolderWithoutDownloadingAgain(t *testing.T) {
	p, b, procs, s, srv := releaseProject(t)
	if p.Built(true) {
		t.Fatal("nothing is there yet")
	}
	if err := p.Fetch(true); err != nil {
		t.Fatal(err)
	}
	if err := p.Build(s); err != nil {
		t.Fatal(err)
	}
	dir := filepath.Join(p.Releases, "0.0.1")
	var lines []string
	for _, c := range b.builds {
		lines = append(lines, strings.Join(c.argv, " "))
	}
	python := venvPython(filepath.Join(dir, "agent-venv"))
	want := []string{
		"uv venv --python 3.12 " + filepath.Join(dir, "agent-venv"),
		"uv pip install --python " + python + " --require-hashes -r " + filepath.Join(dir, "flowark-agent-0.0.1-requirements.txt"),
		"uv pip install --python " + python + " --no-deps " + filepath.Join(dir, "flowark_agent-0.0.1-py3-none-any.whl"),
	}
	if strings.Join(lines, "\n") != strings.Join(want, "\n") {
		t.Errorf("got\n%s\nwant\n%s", strings.Join(lines, "\n"), strings.Join(want, "\n"))
	}
	if !p.Built(true) || !p.Built(false) {
		t.Fatal("installed")
	}
	srv.Close() // a start needs no download
	if err := p.Fetch(true); err != nil {
		t.Fatal(err)
	}
	if err := p.Up(s); err != nil {
		t.Fatal(err)
	}
	all := ""
	for _, c := range procs.started {
		all += strings.Join(c.Argv, " ") + "\n"
	}
	for _, want := range []string{"-jar " + filepath.Join(dir, "flowark-api-0.0.1.jar"), "--dir " + filepath.Join(dir, "web"), python + " -m uvicorn"} {
		if !strings.Contains(all, want) {
			t.Errorf("missing %q in\n%s", want, all)
		}
	}

	// removing keeps the data
	_ = os.WriteFile(filepath.Join(p.Dir, "data", "flowark.db"), []byte("d"), 0o600)
	e, err := p.Existing()
	if err != nil || !strings.Contains(strings.Join(e.Containers, " "), "0.0.1 downloaded") {
		t.Errorf("%+v %v", e, err)
	}
	if err := p.Remove(true); err != nil {
		t.Fatal(err)
	}
	if fileExists(p.Releases) || !fileExists(filepath.Join(p.Dir, "data", "flowark.db")) {
		t.Error("releases go, data stays")
	}
}

func TestShouldNotCountAHalfInstalledAgent(t *testing.T) {
	p, b, _, s, _ := releaseProject(t)
	b.fail = "--no-deps"
	err := p.Build(s)
	if err == nil || !strings.Contains(err.Error(), "installing the agent failed") || !strings.Contains(err.Error(), "uv: boom") {
		t.Fatalf("err = %v", err)
	}
	if p.Built(true) {
		t.Error("not installed")
	}
}

func TestShouldInstallPackagesFromACompanyIndex(t *testing.T) {
	p, b, _, s, _ := releaseProject(t)
	p.Getenv = func(k string) string {
		if k == "FLOWARK_PYPI_INDEX_URL" {
			return "https://pypi.example.com/simple"
		}
		return ""
	}
	if err := p.Build(s); err != nil {
		t.Fatal(err)
	}
	if got := strings.Join(b.builds[1].argv, " "); !strings.Contains(got, "--index-url https://pypi.example.com/simple") {
		t.Errorf("%s", got)
	}
}
