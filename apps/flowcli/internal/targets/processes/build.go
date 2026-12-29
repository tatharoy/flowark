package processes

import (
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"sort"
	"strings"

	"github.com/tatharoy/flowark/apps/flowcli/internal/releases"
)

// Builder runs a build command with its output going to a log file.
type Builder interface {
	RunLogged(dir string, env []string, log string, argv []string) error
}

// OSBuilder runs real commands.
type OSBuilder struct{}

// RunLogged runs argv in dir and writes everything it prints to log.
func (OSBuilder) RunLogged(dir string, env []string, log string, argv []string) error {
	f, err := os.OpenFile(log, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o600)
	if err != nil {
		return err
	}
	defer f.Close()
	cmd := exec.Command(argv[0], argv[1:]...)
	cmd.Dir, cmd.Env = dir, env
	cmd.Stdout, cmd.Stderr = f, f
	return cmd.Run()
}

func venvPython(venv string) string {
	if runtime.GOOS == "windows" {
		return filepath.Join(venv, "Scripts", "python.exe")
	}
	return filepath.Join(venv, "bin", "python")
}

// A release's files and what is made from them stay in its own folder; a build from source goes into Dir.
func (p *Project) home() string {
	if p.Release != "" {
		return filepath.Join(p.Releases, p.Release)
	}
	return p.Dir
}

func (p *Project) jar() string {
	if p.Release != "" {
		return filepath.Join(p.home(), releases.JarName(p.Release))
	}
	return filepath.Join(p.Dir, "flowark-api.jar")
}
func (p *Project) webDir() string  { return filepath.Join(p.home(), "web") }
func (p *Project) venv() string    { return filepath.Join(p.home(), "agent-venv") }
func (p *Project) logsDir() string { return filepath.Join(p.Dir, "logs") }

// installedMark is written into the agent's environment when everything is installed in it.
func (p *Project) installedMark() string { return filepath.Join(p.venv(), ".flowcli-installed") }

// Built reports whether the programs are there to run.
func (p *Project) Built(ai bool) bool {
	files := []string{p.jar(), filepath.Join(p.webDir(), "index.html")}
	if ai {
		files = append(files, venvPython(p.venv()))
		if p.Release != "" {
			files = append(files, p.installedMark())
		}
	}
	for _, f := range files {
		if _, err := os.Stat(f); err != nil {
			return false
		}
	}
	return true
}

// Build makes the programs ready to run: from a release, or by building the API, the web app and, with AI Assist, the agent's
// Python environment from the source code.
func (p *Project) Build(spec Spec) error {
	if p.Release != "" {
		return p.install(spec)
	}
	if p.Source == "" {
		return fmt.Errorf("building from source needs the folder of the Flowark source code: run flowcli setup --restart and give it")
	}
	if err := os.MkdirAll(p.logsDir(), 0o700); err != nil {
		return err
	}
	windows := runtime.GOOS == "windows"
	var paths []string
	for _, tool := range []string{spec.Tools.Java, spec.Tools.Node} {
		if filepath.IsAbs(tool) || strings.ContainsRune(tool, filepath.Separator) {
			paths = append(paths, filepath.Dir(tool))
		}
	}
	env := map[string]string{}
	if filepath.IsAbs(spec.Tools.Java) {
		env["JAVA_HOME"] = filepath.Dir(filepath.Dir(spec.Tools.Java))
	}
	if registry := p.getenv("FLOWARK_NPM_REGISTRY"); registry != "" {
		env["npm_config_registry"] = registry
	}

	gradle := []string{filepath.Join(p.Source, "gradlew.bat")}
	if !windows {
		gradle = []string{"sh", filepath.Join(p.Source, "gradlew")}
	}
	gradle = append(gradle, "--no-daemon", "--console=plain", ":apps:flowark-api-service:bootJar")
	if err := p.step("the API", "build-api.log", p.Source, mergeEnv(os.Environ(), env, paths, windows), gradle); err != nil {
		return err
	}
	if err := p.copyJar(); err != nil {
		return err
	}

	web := filepath.Join(p.Source, "apps", "flowark-web")
	npm := "npm"
	if spec.Tools.Node != "" {
		name := "npm"
		if windows {
			name = "npm.cmd"
		}
		if beside := filepath.Join(filepath.Dir(spec.Tools.Node), name); fileExists(beside) {
			npm = beside
		}
	}
	webEnv := mergeEnv(os.Environ(), env, paths, windows)
	if err := p.step("the web app (packages)", "build-web-install.log", web, webEnv, []string{npm, "ci", "--no-audit", "--no-fund"}); err != nil {
		return err
	}
	if err := p.step("the web app", "build-web.log", web, webEnv, []string{npm, "run", "build"}); err != nil {
		return err
	}
	if err := os.RemoveAll(p.webDir()); err != nil {
		return err
	}
	if err := copyDir(filepath.Join(web, "dist"), p.webDir()); err != nil {
		return fmt.Errorf("could not copy the built web app: %w", err)
	}

	if !spec.AI {
		return nil
	}
	uv := spec.Tools.UV
	if uv == "" {
		uv = "uv"
	}
	// the environment goes into flowcli's folder, so a development environment in the checkout is left as it is
	agentEnv := mergeEnv(os.Environ(), map[string]string{"UV_PROJECT_ENVIRONMENT": p.venv(), "UV_PYTHON": "3.12"}, nil, windows)
	return p.step("the agent (Python packages)", "build-agent.log", filepath.Join(p.Source, "apps", "flowark-agent"), agentEnv,
		[]string{uv, "sync", "--frozen", "--no-dev", "--extra", "anthropic"})
}

func (p *Project) step(what, log, dir string, env, argv []string) error {
	return p.run("Building", what, log, dir, env, argv)
}

func (p *Project) run(doing, what, log, dir string, env, argv []string) error {
	path := filepath.Join(p.logsDir(), log)
	fmt.Fprintf(p.Out, "%s %s... (log: %s)\n", doing, what, path)
	if err := p.Builder.RunLogged(dir, env, path, argv); err != nil {
		return fmt.Errorf("%s %s failed: %w\n%s\nThe whole log: %s", strings.ToLower(doing), what, err, tail(path, 30), path)
	}
	return nil
}

func (p *Project) copyJar() error {
	found, _ := filepath.Glob(filepath.Join(p.Source, "apps", "flowark-api-service", "build", "libs", "*.jar"))
	var jars []string
	for _, f := range found {
		if !strings.HasSuffix(f, "-plain.jar") {
			jars = append(jars, f)
		}
	}
	if len(jars) == 0 {
		return fmt.Errorf("the build made no API program in apps/flowark-api-service/build/libs")
	}
	sort.Slice(jars, func(i, j int) bool { return modified(jars[i]) > modified(jars[j]) })
	return copyFile(jars[0], p.jar(), 0o600)
}

func modified(path string) int64 {
	st, err := os.Stat(path)
	if err != nil {
		return 0
	}
	return st.ModTime().UnixNano()
}

func fileExists(path string) bool {
	_, err := os.Stat(path)
	return err == nil
}

func copyFile(from, to string, mode os.FileMode) error {
	in, err := os.Open(from)
	if err != nil {
		return err
	}
	defer in.Close()
	if err := os.MkdirAll(filepath.Dir(to), 0o700); err != nil {
		return err
	}
	out, err := os.OpenFile(to, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, mode)
	if err != nil {
		return err
	}
	_, err = io.Copy(out, in)
	if cerr := out.Close(); err == nil {
		err = cerr
	}
	return err
}

func copyDir(from, to string) error {
	return filepath.WalkDir(from, func(path string, d os.DirEntry, err error) error {
		if err != nil {
			return err
		}
		rel, err := filepath.Rel(from, path)
		if err != nil {
			return err
		}
		if d.IsDir() {
			return os.MkdirAll(filepath.Join(to, rel), 0o700)
		}
		return copyFile(path, filepath.Join(to, rel), 0o600)
	})
}

// tail is the last lines of a log.
func tail(path string, lines int) string {
	const most = 64 << 10
	f, err := os.Open(path)
	if err != nil {
		return ""
	}
	defer f.Close()
	if st, err := f.Stat(); err == nil && st.Size() > most {
		_, _ = f.Seek(-most, io.SeekEnd)
	}
	data, _ := io.ReadAll(f)
	all := strings.Split(strings.TrimRight(string(data), "\r\n"), "\n")
	if len(all) > lines {
		all = all[len(all)-lines:]
	}
	return strings.Join(all, "\n")
}

// mergeEnv puts set over base and prepends folders to PATH. On Windows variable names do not depend on case.
func mergeEnv(base []string, set map[string]string, path []string, windows bool) []string {
	key := func(k string) string {
		if windows {
			return strings.ToUpper(k)
		}
		return k
	}
	values, spelled := map[string]string{}, map[string]string{}
	for _, e := range base {
		if k, v, ok := strings.Cut(e, "="); ok && k != "" {
			values[key(k)], spelled[key(k)] = v, k
		}
	}
	for k, v := range set {
		values[key(k)], spelled[key(k)] = v, k
	}
	if len(path) > 0 {
		p := key("PATH")
		if spelled[p] == "" {
			spelled[p] = "PATH"
		}
		joined := strings.Join(path, string(os.PathListSeparator))
		if values[p] != "" {
			joined += string(os.PathListSeparator) + values[p]
		}
		values[p] = joined
	}
	out := make([]string, 0, len(values))
	for k, v := range values {
		out = append(out, spelled[k]+"="+v)
	}
	sort.Strings(out)
	return out
}
