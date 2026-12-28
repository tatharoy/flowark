package vendorcli

import (
	"archive/tar"
	"archive/zip"
	"bytes"
	"compress/gzip"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"io"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
)

func zipOf(files map[string]string) []byte {
	var b bytes.Buffer
	w := zip.NewWriter(&b)
	for n, c := range files {
		f, _ := w.Create(n)
		_, _ = f.Write([]byte(c))
	}
	_ = w.Close()
	return b.Bytes()
}

func tarOf(files map[string]string) []byte {
	var b bytes.Buffer
	gz := gzip.NewWriter(&b)
	w := tar.NewWriter(gz)
	for n, c := range files {
		_ = w.WriteHeader(&tar.Header{Name: n, Mode: 0o755, Size: int64(len(c)), Typeflag: tar.TypeReg})
		_, _ = w.Write([]byte(c))
	}
	_ = w.Close()
	_ = gz.Close()
	return b.Bytes()
}

func sum(b []byte) string { s := sha256.Sum256(b); return hex.EncodeToString(s[:]) }

func manager(t *testing.T, goos string, archive []byte, digest string) (*Manager, *[]string) {
	t.Helper()
	var fetched []string
	file := "dtctl.zip"
	if goos != "windows" {
		file = "dtctl.tar.gz"
	}
	return &Manager{
		Dir: t.TempDir(), GOOS: goos, Arch: "amd64",
		Tools: []catalog.CLITool{{ID: "dtctl", Version: "0.40.0", URL: "https://example.test/v{version}/{file}", URLEnv: "FLOWARK_DTCTL_URL",
			VersionArgs: []string{"version"}, Assets: map[string]catalog.Asset{goos + "/amd64": {File: file, SHA256: digest}}}},
		Fetch: func(url string) (io.ReadCloser, error) {
			fetched = append(fetched, url)
			return io.NopCloser(bytes.NewReader(archive)), nil
		},
		LookPath: func(string) (string, error) { return "", errors.New("not found") },
		Output:   func(string, ...string) (string, error) { return "dtctl version 0.40.0", nil },
	}, &fetched
}

func TestShouldInstallOnlyAVerifiedDownload(t *testing.T) {
	cases := []struct {
		name, goos, binary string
		archive            []byte
	}{
		{"windows zip", "windows", "dtctl.exe", zipOf(map[string]string{"README.md": "r", "dtctl.exe": "BIN"})},
		{"linux tar", "linux", "dtctl", tarOf(map[string]string{"README.md": "r", "dtctl": "BIN"})},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			m, fetched := manager(t, c.goos, c.archive, sum(c.archive))
			path, err := m.Install("dtctl")
			if err != nil {
				t.Fatal(err)
			}
			if path != filepath.Join(m.Dir, c.binary) {
				t.Errorf("path = %s", path)
			}
			if data, _ := os.ReadFile(path); string(data) != "BIN" {
				t.Errorf("content = %q", data)
			}
			if !strings.HasPrefix((*fetched)[0], "https://example.test/v0.40.0/dtctl.") {
				t.Errorf("url = %v", *fetched)
			}
			if found, version, ok := m.Find("dtctl"); !ok || found != path || version != "0.40.0" {
				t.Errorf("find = %q %q %v", found, version, ok)
			}
			entries, _ := os.ReadDir(m.Dir)
			if len(entries) != 1 {
				t.Errorf("only the program stays: %v", entries)
			}
		})
	}
}

func TestShouldRefuseAWrongChecksum(t *testing.T) {
	archive := zipOf(map[string]string{"dtctl.exe": "EVIL"})
	m, _ := manager(t, "windows", archive, strings.Repeat("0", 64))
	if _, err := m.Install("dtctl"); err == nil || !strings.Contains(err.Error(), "checksum") {
		t.Fatalf("err = %v", err)
	}
	if entries, _ := os.ReadDir(m.Dir); len(entries) != 0 {
		t.Errorf("nothing may be left behind: %v", entries)
	}
}

func TestShouldUseTheCompanyDownloadAddress(t *testing.T) {
	archive := zipOf(map[string]string{"dtctl.exe": "BIN"})
	m, fetched := manager(t, "windows", archive, sum(archive))
	m.Getenv = func(k string) string {
		if k == "FLOWARK_DTCTL_URL" {
			return "https://mirror.test/dtctl.zip"
		}
		return ""
	}
	if _, err := m.Install("dtctl"); err != nil {
		t.Fatal(err)
	}
	if (*fetched)[0] != "https://mirror.test/dtctl.zip" {
		t.Errorf("url = %v", *fetched)
	}
}

func TestShouldOnlyAcceptAProgramThatIsNewEnough(t *testing.T) {
	m, _ := manager(t, "linux", nil, "")
	m.LookPath = func(string) (string, error) { return "/usr/bin/dtctl", nil }
	for out, want := range map[string]bool{"dtctl version 0.39.9": false, "dtctl version 0.40.0": true, "dtctl 0.41.0 (abc)": true, "1.0.0": true, "?": false} {
		m.Output = func(string, ...string) (string, error) { return out, nil }
		if _, _, ok := m.Find("dtctl"); ok != want {
			t.Errorf("%q: ok = %v", out, ok)
		}
	}
}

func TestShouldSayWhenThereIsNoBuildForThisMachine(t *testing.T) {
	m, _ := manager(t, "linux", nil, "")
	m.Arch = "riscv64"
	if _, ok := m.Pinned("dtctl"); ok {
		t.Error("no asset for this machine")
	}
	if _, err := m.Install("dtctl"); err == nil {
		t.Error("cannot install")
	}
}

// The pins in the catalog follow the agent's Dockerfile.
func TestShouldPinTheSameVersionsAsTheAgentImage(t *testing.T) {
	data, err := os.ReadFile("../../../flowark-agent/Dockerfile")
	if err != nil {
		t.Fatal(err)
	}
	cat, err := catalog.Load()
	if err != nil {
		t.Fatal(err)
	}
	arg := func(name string) string {
		m := regexp.MustCompile(`(?m)^ARG ` + name + `=(\S+)`).FindStringSubmatch(string(data))
		if m == nil {
			t.Fatalf("no ARG %s", name)
		}
		return m[1]
	}
	want := map[string]string{"dtctl": arg("DTCTL_VERSION"), "pup": arg("PUP_VERSION")}
	for _, tool := range cat.CLITools {
		if tool.Version != want[tool.ID] {
			t.Errorf("%s: %s, the image has %s", tool.ID, tool.Version, want[tool.ID])
		}
		for platform, a := range tool.Assets {
			if len(a.SHA256) != 64 {
				t.Errorf("%s %s: no checksum", tool.ID, platform)
			}
		}
		if tool.ID == "pup" && tool.Assets["linux/amd64"].SHA256 != arg("PUP_SHA256") {
			t.Error("pup's Linux checksum differs from the image's")
		}
	}
	if len(cat.CLITools) != 2 {
		t.Errorf("tools = %v", cat.CLITools)
	}
}
