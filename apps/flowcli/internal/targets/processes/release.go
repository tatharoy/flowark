package processes

import (
	"fmt"
	"os"
	"path/filepath"
	"runtime"

	"github.com/tatharoy/flowark/apps/flowcli/internal/releases"
)

// githubSource is where releases come from: the repository's GitHub releases or the given mirror folder. A token is read from
// the environment for a private repository, and never stored or printed.
func (p *Project) githubSource(baseURL string) *releases.Source {
	token := p.getenv("GITHUB_TOKEN")
	if token == "" {
		token = p.getenv("GH_TOKEN")
	}
	return &releases.Source{Repo: p.getenv("FLOWCLI_REPO"), BaseURL: baseURL, Token: token, Out: p.Out}
}

// UseRelease runs the downloaded release of this version; "" runs what was built from the source code.
func (p *Project) UseRelease(version, baseURL string) { p.Release, p.BaseURL = version, baseURL }

// LatestRelease is the version of the latest stable release.
func (p *Project) LatestRelease(baseURL string) (string, error) { return p.NewSource(baseURL).Latest() }

// Fetch downloads the files of the release in use and checks them; what is there already is kept.
func (p *Project) Fetch(ai bool) error {
	_, err := p.fetch(ai)
	return err
}

func (p *Project) fetch(ai bool) (releases.Files, error) {
	// checked here too: the version names a folder
	if !releases.ValidVersion(p.Release) {
		return releases.Files{}, fmt.Errorf("%q is not a version like 1.2.3", p.Release)
	}
	return p.NewSource(p.BaseURL).Download(p.Release, p.home(), ai)
}

// install unpacks the web app and, with AI Assist, makes the agent's Python environment: the pinned requirements with every
// hash checked, then the wheel on top of them.
func (p *Project) install(spec Spec) error {
	files, err := p.fetch(spec.AI)
	if err != nil {
		return err
	}
	if err := os.MkdirAll(p.logsDir(), 0o700); err != nil {
		return err
	}
	if err := releases.Unpack(files.Web, p.webDir()); err != nil {
		return fmt.Errorf("could not unpack the web app: %w", err)
	}
	if !fileExists(filepath.Join(p.webDir(), "index.html")) {
		return fmt.Errorf("%s has no index.html: it is not the web app", filepath.Base(files.Web))
	}
	if !spec.AI {
		return nil
	}
	uv := spec.Tools.UV
	if uv == "" {
		uv = "uv"
	}
	if err := os.RemoveAll(p.venv()); err != nil {
		return err
	}
	env := mergeEnv(os.Environ(), nil, nil, runtime.GOOS == "windows")
	python := venvPython(p.venv())
	install := []string{uv, "pip", "install", "--python", python}
	if index := p.getenv("FLOWARK_PYPI_INDEX_URL"); index != "" {
		install = append(install, "--index-url", index)
	}
	with := func(args ...string) []string { return append(append([]string{}, install...), args...) }
	steps := []struct {
		what, log string
		argv      []string
	}{
		{"the agent's Python 3.12 environment", "install-agent-venv.log", []string{uv, "venv", "--python", "3.12", p.venv()}},
		{"the agent's Python packages", "install-agent-packages.log", with("--require-hashes", "-r", files.Requirements)},
		{"the agent", "install-agent.log", with("--no-deps", files.Wheel)},
	}
	for _, s := range steps {
		if err := p.run("Installing", s.what, s.log, p.home(), env, s.argv); err != nil {
			return err
		}
	}
	return os.WriteFile(p.installedMark(), []byte(filepath.Base(files.Wheel)+"\n"), 0o600)
}
