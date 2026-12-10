// Package scripts_test checks the install scripts against a fake release server, and that the release workflow, install.sh and
// install.ps1 agree on the names of the flowcli files.
package scripts_test

import (
	"archive/tar"
	"archive/zip"
	"bytes"
	"compress/gzip"
	"crypto/sha256"
	"encoding/hex"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
)

const version = "9.8.7"

func read(t *testing.T, path string) string {
	t.Helper()
	b, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	return string(b)
}

func TestShouldUseTheSameFileNamesInTheWorkflowAndBothScripts(t *testing.T) {
	workflow := read(t, filepath.Join("..", "..", "..", ".github", "workflows", "release.yml"))
	for _, want := range []string{
		`name="flowcli_${VERSION}_${os}_${arch}"`,
		`windows/amd64 windows/arm64 darwin/amd64 darwin/arm64 linux/amd64 linux/arm64`,
		`"$out/$name.zip"`,
		`"$out/$name.tar.gz"`,
		`-X main.version=${VERSION}`,
		`CGO_ENABLED: "0"`,
	} {
		if !strings.Contains(workflow, want) {
			t.Errorf("release.yml lacks %q", want)
		}
	}
	if sh := read(t, "install.sh"); !strings.Contains(sh, `ASSET="flowcli_${VERSION}_${OS}_${ARCH}.tar.gz"`) {
		t.Error("install.sh builds a different file name than release.yml")
	}
	if ps := read(t, "install.ps1"); !strings.Contains(ps, `$asset = "flowcli_${version}_windows_${goarch}.zip"`) {
		t.Error("install.ps1 builds a different file name than release.yml")
	}
}

// release is a fake download folder: file name -> content.
type release map[string][]byte

func (r release) server(t *testing.T, authSeen *[]string) *httptest.Server {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
		if authSeen != nil {
			*authSeen = append(*authSeen, req.Header.Get("Authorization"))
		}
		data, ok := r[strings.TrimPrefix(req.URL.Path, "/")]
		if !ok {
			http.NotFound(w, req)
			return
		}
		_, _ = w.Write(data)
	}))
	t.Cleanup(srv.Close)
	return srv
}

func tarGz(t *testing.T, name, content string) []byte {
	var buf bytes.Buffer
	gz := gzip.NewWriter(&buf)
	tw := tar.NewWriter(gz)
	if err := tw.WriteHeader(&tar.Header{Name: name, Mode: 0o755, Size: int64(len(content))}); err != nil {
		t.Fatal(err)
	}
	_, _ = tw.Write([]byte(content))
	_ = tw.Close()
	_ = gz.Close()
	return buf.Bytes()
}

func zipFile(t *testing.T, name, content string) []byte {
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)
	w, err := zw.Create(name)
	if err != nil {
		t.Fatal(err)
	}
	_, _ = w.Write([]byte(content))
	_ = zw.Close()
	return buf.Bytes()
}

func sums(entries map[string][]byte) []byte {
	var b strings.Builder
	for name, data := range entries {
		h := sha256.Sum256(data)
		b.WriteString(hex.EncodeToString(h[:]) + "  " + name + "\n")
	}
	return []byte(b.String())
}

// fixture makes a release with the archive for one platform and a SHA256SUMS that lists it (and an unrelated file).
func fixture(t *testing.T, asset string, archive []byte) release {
	other := []byte("other")
	return release{
		asset:       archive,
		"other.jar": other,
		"SHA256SUMS": sums(map[string][]byte{
			asset:       archive,
			"other.jar": other,
		}),
	}
}

func run(t *testing.T, cmd *exec.Cmd, env ...string) (string, error) {
	cmd.Env = append(os.Environ(), env...)
	var out bytes.Buffer
	cmd.Stdout, cmd.Stderr = &out, &out
	err := cmd.Run()
	return out.String(), err
}

func shell(t *testing.T) string {
	sh, err := exec.LookPath("sh")
	if err != nil {
		t.Skip("no sh on this machine")
	}
	return sh
}

func shScript(t *testing.T) string {
	p, err := filepath.Abs("install.sh")
	if err != nil {
		t.Fatal(err)
	}
	return p
}

func shEnv(home, dir, url string) []string {
	return []string{"HOME=" + home, "FLOWCLI_INSTALL_DIR=" + dir, "FLOWCLI_BASE_URL=" + url, "FLOWCLI_VERSION=v" + version,
		"FLOWCLI_OS=linux", "FLOWCLI_ARCH=amd64", "GITHUB_TOKEN=", "GH_TOKEN=", "SHELL=/bin/bash"}
}

func TestShouldInstallFlowcliShWhenTheChecksumMatches(t *testing.T) {
	sh := shell(t)
	rel := fixture(t, "flowcli_"+version+"_linux_amd64.tar.gz", tarGz(t, "flowcli", "binary"))
	srv := rel.server(t, nil)
	home, dir := t.TempDir(), filepath.Join(t.TempDir(), "bin")

	out, err := run(t, exec.Command(sh, shScript(t)), shEnv(home, dir, srv.URL)...)
	if err != nil {
		t.Fatalf("install failed: %v\n%s", err, out)
	}
	if got := read(t, filepath.Join(dir, "flowcli")); got != "binary" {
		t.Errorf("installed file = %q", got)
	}
	for _, want := range []string{"Checksum OK", "flowcli setup"} {
		if !strings.Contains(out, want) {
			t.Errorf("output lacks %q:\n%s", want, out)
		}
	}
	// The folder was not on PATH: it is added to the profile of the user's shell.
	if profile := read(t, filepath.Join(home, ".bashrc")); !strings.Contains(profile, dir) {
		t.Errorf(".bashrc does not add %s:\n%s", dir, profile)
	}
	// A second run does not add it twice.
	if out, err = run(t, exec.Command(sh, shScript(t)), shEnv(home, dir, srv.URL)...); err != nil {
		t.Fatalf("second install failed: %v\n%s", err, out)
	}
	if n := strings.Count(read(t, filepath.Join(home, ".bashrc")), dir); n != 1 {
		t.Errorf("PATH line added %d times", n)
	}
}

func TestShouldRefuseAFlowcliShDownloadWhoseChecksumDiffers(t *testing.T) {
	sh := shell(t)
	asset := "flowcli_" + version + "_linux_amd64.tar.gz"
	rel := fixture(t, asset, tarGz(t, "flowcli", "binary"))
	rel[asset] = tarGz(t, "flowcli", "tampered") // SHA256SUMS still describes the original
	srv := rel.server(t, nil)
	home, dir := t.TempDir(), filepath.Join(t.TempDir(), "bin")

	out, err := run(t, exec.Command(sh, shScript(t)), shEnv(home, dir, srv.URL)...)
	if err == nil || !strings.Contains(out, "checksum mismatch") {
		t.Fatalf("expected a checksum failure, got err=%v\n%s", err, out)
	}
	if _, statErr := os.Stat(filepath.Join(dir, "flowcli")); statErr == nil {
		t.Error("flowcli was installed despite the checksum failure")
	}
}

func TestShouldRefuseAFlowcliShDownloadThatSHA256SUMSDoesNotList(t *testing.T) {
	sh := shell(t)
	asset := "flowcli_" + version + "_linux_amd64.tar.gz"
	rel := fixture(t, asset, tarGz(t, "flowcli", "binary"))
	rel["SHA256SUMS"] = sums(map[string][]byte{"other.jar": []byte("other")})
	srv := rel.server(t, nil)

	out, err := run(t, exec.Command(sh, shScript(t)), shEnv(t.TempDir(), filepath.Join(t.TempDir(), "bin"), srv.URL)...)
	if err == nil || !strings.Contains(out, "no entry for "+asset) {
		t.Fatalf("expected a missing entry failure, got err=%v\n%s", err, out)
	}
}

func TestShouldExplainWhatIsNeededWhenFlowcliShGetsA404(t *testing.T) {
	sh := shell(t)
	srv := release{}.server(t, nil)
	out, err := run(t, exec.Command(sh, shScript(t)), shEnv(t.TempDir(), filepath.Join(t.TempDir(), "bin"), srv.URL)...)
	if err == nil {
		t.Fatalf("expected a failure\n%s", out)
	}
	for _, want := range []string{"404", "public release", "GITHUB_TOKEN", "never asks for a"} {
		if !strings.Contains(out, want) {
			t.Errorf("message lacks %q:\n%s", want, out)
		}
	}
}

func TestShouldSendAFlowcliShTokenOnlyWhenTheUserSetsOneAndNeverPrintItOrStoreIt(t *testing.T) {
	sh := shell(t)
	var seen []string
	srv := release{}.server(t, &seen)
	home := t.TempDir()
	env := append(shEnv(home, filepath.Join(t.TempDir(), "bin"), srv.URL), "GITHUB_TOKEN=secret-token-123")
	out, err := run(t, exec.Command(sh, shScript(t)), env...)
	if err == nil {
		t.Fatalf("expected a failure\n%s", out)
	}
	if strings.Contains(out, "secret-token-123") {
		t.Error("the token was printed")
	}
	if len(seen) == 0 || seen[0] != "Bearer secret-token-123" {
		t.Errorf("authorization header seen = %v", seen)
	}
	if !strings.Contains(out, "token was found") {
		t.Errorf("message should say the token was not enough:\n%s", out)
	}
	_ = filepath.Walk(home, func(path string, info os.FileInfo, _ error) error {
		if info != nil && !info.IsDir() && strings.Contains(read(t, path), "secret-token-123") {
			t.Errorf("token stored in %s", path)
		}
		return nil
	})
}

// The PowerShell script runs only on Windows, where it is meant to run. It never changes the real PATH (FLOWCLI_NO_MODIFY_PATH).
func powershell(t *testing.T) string {
	if runtime.GOOS != "windows" {
		t.Skip("install.ps1 is for Windows")
	}
	ps, err := exec.LookPath("powershell.exe")
	if err != nil {
		t.Skip("no Windows PowerShell")
	}
	return ps
}

func psRun(t *testing.T, ps, url, dir string, extra ...string) (string, error) {
	script, _ := filepath.Abs("install.ps1")
	env := append([]string{"FLOWCLI_BASE_URL=" + url, "FLOWCLI_VERSION=v" + version, "FLOWCLI_INSTALL_DIR=" + dir,
		"FLOWCLI_NO_MODIFY_PATH=1", "GITHUB_TOKEN=", "GH_TOKEN="}, extra...)
	return run(t, exec.Command(ps, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", script), env...)
}

func windowsAsset() string {
	arch := "amd64"
	if runtime.GOARCH == "arm64" {
		arch = "arm64"
	}
	return "flowcli_" + version + "_windows_" + arch + ".zip"
}

func TestShouldInstallFlowcliPs1WhenTheChecksumMatches(t *testing.T) {
	ps := powershell(t)
	rel := fixture(t, windowsAsset(), zipFile(t, "flowcli.exe", "binary"))
	srv := rel.server(t, nil)
	dir := filepath.Join(t.TempDir(), "bin")
	out, err := psRun(t, ps, srv.URL, dir)
	if err != nil {
		t.Fatalf("install failed: %v\n%s", err, out)
	}
	if got := read(t, filepath.Join(dir, "flowcli.exe")); got != "binary" {
		t.Errorf("installed file = %q", got)
	}
	if !strings.Contains(out, "Checksum OK") {
		t.Errorf("output lacks the checksum line:\n%s", out)
	}
}

func TestShouldRefuseAFlowcliPs1DownloadWhoseChecksumDiffers(t *testing.T) {
	ps := powershell(t)
	rel := fixture(t, windowsAsset(), zipFile(t, "flowcli.exe", "binary"))
	rel[windowsAsset()] = zipFile(t, "flowcli.exe", "tampered")
	srv := rel.server(t, nil)
	dir := filepath.Join(t.TempDir(), "bin")
	out, err := psRun(t, ps, srv.URL, dir)
	if err == nil || !strings.Contains(out, "checksum mismatch") {
		t.Fatalf("expected a checksum failure, got err=%v\n%s", err, out)
	}
	if _, statErr := os.Stat(filepath.Join(dir, "flowcli.exe")); statErr == nil {
		t.Error("flowcli.exe was installed despite the checksum failure")
	}
}

func TestShouldExplainWhatIsNeededWhenFlowcliPs1GetsA404(t *testing.T) {
	ps := powershell(t)
	srv := release{}.server(t, nil)
	out, err := psRun(t, ps, srv.URL, filepath.Join(t.TempDir(), "bin"))
	if err == nil {
		t.Fatalf("expected a failure\n%s", out)
	}
	for _, want := range []string{"404", "public release", "GITHUB_TOKEN", "never asks for a"} {
		if !strings.Contains(out, want) {
			t.Errorf("message lacks %q:\n%s", want, out)
		}
	}
}
