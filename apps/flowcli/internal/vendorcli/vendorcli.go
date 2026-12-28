// Package vendorcli finds and installs the vendor command line tools the agent reads with (dtctl for Dynatrace, pup for Datadog)
// when Flowark runs without its container image. The versions and checksums are pinned in the catalog; a download is used only when
// its SHA-256 matches.
package vendorcli

import (
	"archive/tar"
	"archive/zip"
	"compress/gzip"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
)

const maxDownload = 200 << 20

// Manager keeps the tools in Dir (~/.flowark/tools).
type Manager struct {
	Dir      string
	GOOS     string
	Arch     string
	Tools    []catalog.CLITool
	Fetch    func(url string) (io.ReadCloser, error)
	LookPath func(name string) (string, error)
	Output   func(name string, args ...string) (string, error)
	Getenv   func(key string) string
}

// New is a manager over the real machine.
func New(dir, goos, arch string, tools []catalog.CLITool) *Manager {
	return &Manager{
		Dir: dir, GOOS: goos, Arch: arch, Tools: tools, Fetch: httpFetch, LookPath: exec.LookPath, Getenv: os.Getenv,
		Output: func(name string, args ...string) (string, error) {
			out, err := exec.Command(name, args...).CombinedOutput()
			return string(out), err
		},
	}
}

func httpFetch(url string) (io.ReadCloser, error) {
	client := &http.Client{Timeout: 10 * time.Minute}
	resp, err := client.Get(url)
	if err != nil {
		return nil, err
	}
	if resp.StatusCode != http.StatusOK {
		resp.Body.Close()
		return nil, fmt.Errorf("%s answered %d", url, resp.StatusCode)
	}
	return resp.Body, nil
}

func (m *Manager) tool(id string) (catalog.CLITool, bool) {
	for _, t := range m.Tools {
		if t.ID == id {
			return t, true
		}
	}
	return catalog.CLITool{}, false
}

// Pinned is the version that would be installed; false when there is no build for this machine.
func (m *Manager) Pinned(id string) (string, bool) {
	t, ok := m.tool(id)
	if !ok {
		return "", false
	}
	if _, ok := t.Assets[m.GOOS+"/"+m.Arch]; !ok {
		return "", false
	}
	return t.Version, true
}

// Directory is where the tools are installed.
func (m *Manager) Directory() string { return m.Dir }

func (m *Manager) binary(id string) string {
	if m.GOOS == "windows" {
		return id + ".exe"
	}
	return id
}

var versionRe = regexp.MustCompile(`\d+\.\d+\.\d+`)

// Find gives a program that is at least the pinned version: flowcli's own copy first, then one on the PATH.
func (m *Manager) Find(id string) (string, string, bool) {
	t, ok := m.tool(id)
	if !ok {
		return "", "", false
	}
	var candidates []string
	own := filepath.Join(m.Dir, m.binary(id))
	if _, err := os.Stat(own); err == nil {
		candidates = append(candidates, own)
	}
	if p, err := m.LookPath(id); err == nil {
		candidates = append(candidates, p)
	}
	for _, c := range candidates {
		out, err := m.Output(c, t.VersionArgs...)
		if v := versionRe.FindString(out); err == nil && v != "" && !older(v, t.Version) {
			return c, v, true
		}
	}
	return "", "", false
}

func older(v, than string) bool {
	a, b := strings.Split(v, "."), strings.Split(than, ".")
	for i := 0; i < len(a) && i < len(b); i++ {
		x, _ := strconv.Atoi(a[i])
		y, _ := strconv.Atoi(b[i])
		if x != y {
			return x < y
		}
	}
	return false
}

// Install downloads the pinned release, checks its SHA-256 and only then takes the program out of the archive.
func (m *Manager) Install(id string) (string, error) {
	t, ok := m.tool(id)
	if !ok {
		return "", fmt.Errorf("flowcli does not know %s", id)
	}
	asset, ok := t.Assets[m.GOOS+"/"+m.Arch]
	if !ok {
		return "", fmt.Errorf("%s is not published for %s/%s", id, m.GOOS, m.Arch)
	}
	url := strings.NewReplacer("{version}", t.Version, "{file}", asset.File).Replace(t.URL)
	if m.Getenv != nil && t.URLEnv != "" && m.Getenv(t.URLEnv) != "" {
		url = m.Getenv(t.URLEnv)
	}
	if err := os.MkdirAll(m.Dir, 0o700); err != nil {
		return "", err
	}
	archive, err := m.download(url, asset.SHA256)
	if archive != "" {
		defer os.Remove(archive)
	}
	if err != nil {
		return "", fmt.Errorf("%s: %w", id, err)
	}
	dest := filepath.Join(m.Dir, m.binary(id))
	tmp := dest + ".new"
	defer os.Remove(tmp)
	if strings.HasSuffix(asset.File, ".zip") {
		err = fromZip(archive, m.binary(id), tmp)
	} else {
		err = fromTarGz(archive, m.binary(id), tmp)
	}
	if err != nil {
		return "", fmt.Errorf("%s: %w", id, err)
	}
	if err := os.Rename(tmp, dest); err != nil {
		return "", err
	}
	return dest, nil
}

func (m *Manager) download(url, want string) (string, error) {
	body, err := m.Fetch(url)
	if err != nil {
		return "", fmt.Errorf("could not download %s: %w", url, err)
	}
	defer body.Close()
	f, err := os.CreateTemp(m.Dir, "download-*")
	if err != nil {
		return "", err
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(io.MultiWriter(f, h), io.LimitReader(body, maxDownload)); err != nil {
		return f.Name(), err
	}
	if got := hex.EncodeToString(h.Sum(nil)); !strings.EqualFold(got, want) {
		return f.Name(), fmt.Errorf("the checksum of %s is %s, expected %s: it is not used", url, got, want)
	}
	return f.Name(), nil
}

var errNotInArchive = errors.New("the program is not in the downloaded archive")

func write(dest string, r io.Reader) error {
	f, err := os.OpenFile(dest, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o700)
	if err != nil {
		return err
	}
	_, err = io.Copy(f, io.LimitReader(r, maxDownload))
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	return err
}

func fromZip(archive, name, dest string) error {
	z, err := zip.OpenReader(archive)
	if err != nil {
		return err
	}
	defer z.Close()
	for _, f := range z.File {
		if path.Base(f.Name) == name && !f.FileInfo().IsDir() {
			r, err := f.Open()
			if err != nil {
				return err
			}
			defer r.Close()
			return write(dest, r)
		}
	}
	return errNotInArchive
}

func fromTarGz(archive, name, dest string) error {
	f, err := os.Open(archive)
	if err != nil {
		return err
	}
	defer f.Close()
	gz, err := gzip.NewReader(f)
	if err != nil {
		return err
	}
	tr := tar.NewReader(gz)
	for {
		h, err := tr.Next()
		if err == io.EOF {
			return errNotInArchive
		}
		if err != nil {
			return err
		}
		if h.Typeflag == tar.TypeReg && path.Base(h.Name) == name {
			return write(dest, tr)
		}
	}
}
