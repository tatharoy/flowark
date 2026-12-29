package processes

import (
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"time"

	"github.com/tatharoy/flowark/apps/flowcli/internal/releases"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
)

// Project is one Flowark installation that runs as programs.
type Project struct {
	Dir    string // ~/.flowark/processes
	Source string // the repository checkout
	// Releases holds the downloaded releases, one folder per version. Release is the version that runs, or "" to run what
	// was built from the source code; BaseURL is a mirror folder to download from ("" for GitHub).
	Releases, Release, BaseURL string
	// NewSource is where releases are downloaded from (replaceable in tests).
	NewSource func(baseURL string) *releases.Source
	Out       io.Writer
	Builder   Builder
	Procs     Processes
	Probe     func(url string) error
	Sleep     func(time.Duration)
	Timeout   time.Duration // how long to wait for the programs to answer
	// PortBusy reports whether another program has a port on this machine.
	PortBusy func(port int) bool
	// Executable is flowcli itself, which also serves the web app.
	Executable func() (string, error)
	Getenv     func(string) string
}

// NewProject is a project in dir that builds and runs real programs.
func NewProject(dir string) *Project {
	p := &Project{
		Releases: filepath.Join(filepath.Dir(dir), "releases"),
		Dir:      dir, Out: os.Stdout, Builder: OSBuilder{}, Procs: OSProcesses{}, Probe: httpProbe, Sleep: time.Sleep,
		Timeout: 5 * time.Minute, PortBusy: portBusy, Executable: os.Executable, Getenv: os.Getenv,
	}
	p.NewSource = p.githubSource
	return p
}

func httpProbe(url string) error {
	client := &http.Client{Timeout: 4 * time.Second, Transport: &http.Transport{Proxy: nil}}
	resp, err := client.Get(url)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 400 {
		return fmt.Errorf("answered %d", resp.StatusCode)
	}
	return nil
}

// portBusy also connects: on Windows a port another program has on one address can still be bound on another.
func portBusy(port int) bool {
	for _, host := range []string{"127.0.0.1", "::1"} {
		if c, err := net.DialTimeout("tcp", net.JoinHostPort(host, strconv.Itoa(port)), 500*time.Millisecond); err == nil {
			_ = c.Close()
			return true
		}
	}
	l, err := net.Listen("tcp", "127.0.0.1:"+strconv.Itoa(port))
	if err != nil {
		return true
	}
	_ = l.Close()
	return false
}

func (p *Project) getenv(k string) string {
	if p.Getenv == nil {
		return ""
	}
	return p.Getenv(k)
}

// SetSource says where the Flowark source code is.
func (p *Project) SetSource(dir string) { p.Source = dir }

// Directory is where flowcli keeps the files of this installation.
func (p *Project) Directory() string { return p.Dir }

// FreePorts gives the preferred ports, moved up where another program has them.
func (p *Project) FreePorts(want Ports) (Ports, error) {
	taken := map[int]bool{}
	pick := func(port int, what string) (int, error) {
		for n := port; n < port+100; n++ {
			if !taken[n] && !p.PortBusy(n) {
				taken[n] = true
				return n, nil
			}
		}
		return 0, fmt.Errorf("no free port found near %d for %s", port, what)
	}
	var out Ports
	var err error
	if out.Web, err = pick(want.Web, "the web app"); err != nil {
		return out, err
	}
	if out.API, err = pick(want.API, "the API"); err != nil {
		return out, err
	}
	out.Agent, err = pick(want.Agent, "the agent")
	return out, err
}

// The programs, in the order they start. A pid file in run/ says which process is ours.
var services = []string{"api", "agent", "web"}

type pidFile struct {
	Record
	Port int    `json:"port"`
	URL  string `json:"url"`
}

func (p *Project) pidPath(name string) string { return filepath.Join(p.Dir, "run", name+".pid") }

func (p *Project) read(name string) (pidFile, bool) {
	var f pidFile
	data, err := os.ReadFile(p.pidPath(name))
	if err != nil || json.Unmarshal(data, &f) != nil {
		return pidFile{}, false
	}
	return f, true
}

// The ports of the last start are kept in run/ports.json after a stop, so the address stays the same next time.
func (p *Project) portsPath() string { return filepath.Join(p.Dir, "run", "ports.json") }

// SavedPorts are the ports of the last start (zero before the first).
func (p *Project) SavedPorts() Ports {
	var v Ports
	if data, err := os.ReadFile(p.portsPath()); err == nil {
		_ = json.Unmarshal(data, &v)
	}
	return v
}

// WebURL is where the web app answers.
func (p *Project) WebURL() string {
	if f, ok := p.read("web"); ok && f.URL != "" {
		return f.URL
	}
	if port := p.SavedPorts().Web; port > 0 {
		return fmt.Sprintf("http://localhost:%d", port)
	}
	return "http://localhost:5173"
}

func (p *Project) dtctlConfig() string { return filepath.Join(p.Dir, "dtctl-config.yaml") }

// writeDtctlConfig writes what the agent image's docker-entrypoint.sh writes: a read-only context, with the token left as a
// placeholder that dtctl expands from its environment when the agent runs it. So no token is on disk.
func (p *Project) writeDtctlConfig(environment string) error {
	if strings.ContainsAny(environment, "\r\n #") {
		return fmt.Errorf("%q is not a Dynatrace address", environment)
	}
	content := strings.Join([]string{
		"apiVersion: v1", "kind: Config", "current-context: flowark", "contexts:", "    - name: flowark", "      context:",
		"        environment: " + environment, "        token-ref: flowark-token", "        safety-level: readonly",
		"tokens:", "    - name: flowark-token", "      token: ${DT_API_TOKEN}", "preferences:", "    output: json", "",
	}, "\n")
	return os.WriteFile(p.dtctlConfig(), []byte(content), 0o600)
}

// Up starts the programs in the background and waits until they answer. When one of them fails, all are stopped again.
func (p *Project) Up(spec Spec) error {
	for _, dir := range []string{"run", "logs", "data", "bin"} {
		if err := os.MkdirAll(filepath.Join(p.Dir, dir), 0o700); err != nil {
			return err
		}
	}
	if data, err := json.Marshal(spec.Ports); err == nil {
		if err := os.WriteFile(p.portsPath(), data, 0o600); err != nil {
			return err
		}
	}
	// a copy of flowcli serves the web app, so the one the person runs can be replaced while Flowark is up
	self, err := p.Executable()
	if err != nil {
		return err
	}
	front := filepath.Join(p.Dir, "bin", "flowcli-web")
	if runtime.GOOS == "windows" {
		front += ".exe"
	}
	if err := copyFile(self, front, 0o700); err != nil {
		return fmt.Errorf("could not prepare the web server: %w", err)
	}

	windows := runtime.GOOS == "windows"
	env := func(set map[string]string) []string { return mergeEnv(os.Environ(), set, nil, windows) }
	loopback := func(port int) string { return "http://127.0.0.1:" + strconv.Itoa(port) }

	java := spec.Tools.Java
	if java == "" {
		java = "java"
	}
	argv := []string{java}
	if p.getenv("JAVA_TOOL_OPTIONS") == "" {
		argv = append(argv, "-Xmx768m")
	}
	type program struct {
		cmd    Command
		port   int
		url    string
		health string
	}
	programs := []program{{
		cmd:  Command{Name: "api", Argv: append(argv, "-jar", p.jar()), Env: env(spec.APIEnv)},
		port: spec.Ports.API, url: loopback(spec.Ports.API), health: loopback(spec.Ports.API) + "/actuator/health/readiness",
	}}
	if spec.AI {
		agent := map[string]string{"PYTHONUNBUFFERED": "1", "PYTHONUTF8": "1"}
		for k, v := range spec.AgentEnv {
			agent[k] = v
		}
		if spec.Tools.Dtctl != "" && spec.DynatraceURL != "" {
			if err := p.writeDtctlConfig(spec.DynatraceURL); err != nil {
				return err
			}
			agent["FLOWARK_AGENT__DYNATRACE__BINARY"] = spec.Tools.Dtctl
			agent["FLOWARK_AGENT__DYNATRACE__CONFIG_FILE"] = p.dtctlConfig()
		}
		if spec.Tools.Pup != "" {
			agent["FLOWARK_AGENT__DATADOG__BINARY"] = spec.Tools.Pup
		}
		programs = append(programs, program{
			cmd: Command{Name: "agent", Env: env(agent), Argv: []string{venvPython(p.venv()), "-m", "uvicorn",
				"flowark_agent.app:create_app", "--factory", "--host", "127.0.0.1", "--port", strconv.Itoa(spec.Ports.Agent)}},
			port: spec.Ports.Agent, url: loopback(spec.Ports.Agent), health: loopback(spec.Ports.Agent) + "/healthz",
		})
	}
	webArgs := []string{front, "web-front", "--port", strconv.Itoa(spec.Ports.Web), "--dir", p.webDir(), "--api", loopback(spec.Ports.API)}
	webURL := fmt.Sprintf("http://localhost:%d", spec.Ports.Web)
	if origin := spec.APIEnv["FLOWARK_CORS_ALLOWED_ORIGINS"]; origin != "" {
		if u, err := url.Parse(origin); err == nil && u.Host != "" {
			webURL = origin
			webArgs = append(webArgs, "--host", u.Hostname())
		}
	}
	programs = append(programs, program{
		cmd:  Command{Name: "web", Argv: webArgs, Env: env(nil)},
		port: spec.Ports.Web, url: webURL, health: loopback(spec.Ports.Web) + "/",
	})

	started := map[string]Record{}
	fail := func(err error) error {
		_ = p.Stop()
		return err
	}
	for _, pr := range programs {
		c := pr.cmd
		c.Dir = p.Dir
		c.Log = filepath.Join(p.logsDir(), c.Name+".log")
		_ = os.Rename(c.Log, c.Log+".1") // the last run's log stays
		rec, err := p.Procs.Start(c)
		if err != nil {
			return fail(fmt.Errorf("could not start the %s: %w", c.Name, err))
		}
		started[c.Name] = rec
		data, err := json.Marshal(pidFile{Record: rec, Port: pr.port, URL: pr.url})
		if err == nil {
			err = os.WriteFile(p.pidPath(c.Name), data, 0o600)
		}
		if err != nil {
			_ = p.Procs.Kill(rec)
			return fail(err)
		}
	}

	deadline := time.Now().Add(p.Timeout)
	for {
		var waiting error
		for _, pr := range programs {
			name := pr.cmd.Name
			log := filepath.Join(p.logsDir(), name+".log")
			if !p.Procs.Alive(started[name]) {
				return fail(fmt.Errorf("the %s stopped:\n%s\nThe whole log: %s", name, tail(log, 30), log))
			}
			if err := p.Probe(pr.health); err != nil && waiting == nil {
				waiting = fmt.Errorf("the %s does not answer: %w (log: %s)", name, err, log)
			}
		}
		if waiting == nil {
			return nil
		}
		if time.Now().After(deadline) {
			return fail(fmt.Errorf("%w; see what happened with: flowcli logs", waiting))
		}
		p.Sleep(2 * time.Second)
	}
}

// Stop ends the programs flowcli started, each with everything it started, and keeps the data. A pid that now belongs to another
// program is left alone.
func (p *Project) Stop() error {
	var failed []string
	for _, name := range services {
		f, ok := p.read(name)
		if !ok {
			continue
		}
		if p.Procs.Alive(f.Record) {
			if err := p.Procs.Kill(f.Record); err != nil {
				failed = append(failed, fmt.Sprintf("%s (pid %d): %v", name, f.PID, err))
				continue
			}
		}
		if err := os.Remove(p.pidPath(name)); err != nil && !os.IsNotExist(err) {
			return err
		}
	}
	if len(failed) > 0 {
		return fmt.Errorf("could not stop %s", strings.Join(failed, ", "))
	}
	return nil
}

// Status says which programs run.
func (p *Project) Status() (string, error) {
	var b strings.Builder
	web := false
	for _, name := range services {
		f, ok := p.read(name)
		if !ok || !p.Procs.Alive(f.Record) {
			fmt.Fprintf(&b, "%-6s stopped\n", name)
			continue
		}
		fmt.Fprintf(&b, "%-6s running (pid %d)  %s\n", name, f.PID, f.URL)
		web = web || name == "web"
	}
	if web {
		fmt.Fprintf(&b, "Open Flowark at %s\n", p.WebURL())
	}
	return b.String(), nil
}

// Logs shows the end of a program's log: api, agent or web (all three when none is named).
func (p *Project) Logs(service string) error {
	wanted := services
	if service != "" {
		wanted = nil
		for _, s := range services {
			if s == service {
				wanted = []string{s}
			}
		}
		if wanted == nil {
			return fmt.Errorf("there is no %q here: name api, agent or web", service)
		}
	}
	for _, name := range wanted {
		if len(wanted) > 1 {
			fmt.Fprintf(p.Out, "==== %s ====\n", name)
		}
		path := filepath.Join(p.logsDir(), name+".log")
		if !fileExists(path) {
			fmt.Fprintln(p.Out, "(no log yet)")
			continue
		}
		fmt.Fprintln(p.Out, tail(path, 200))
	}
	return nil
}

// Existing is what an earlier installation left in flowcli's folder.
func (p *Project) Existing() (docker.Existing, error) {
	var e docker.Existing
	if versions, err := os.ReadDir(p.Releases); err == nil {
		for _, v := range versions {
			if v.IsDir() {
				e.Containers = append(e.Containers, "Flowark "+v.Name()+" downloaded in "+p.Releases)
			}
		}
	}
	if fileExists(filepath.Join(p.Dir, "flowark-api.jar")) {
		e.Containers = append(e.Containers, "Flowark built in "+p.Dir)
	}
	for _, name := range services {
		if f, ok := p.read(name); ok && p.Procs.Alive(f.Record) {
			e.Containers = append(e.Containers, fmt.Sprintf("the %s, running (pid %d)", name, f.PID))
		}
	}
	data := filepath.Join(p.Dir, "data")
	if entries, err := os.ReadDir(data); err == nil && len(entries) > 0 {
		e.Volume = data + " (the database files)"
	}
	return e, nil
}

// Remove stops the programs and deletes what flowcli built, downloaded and wrote; the database files only when keepData is false.
func (p *Project) Remove(keepData bool) error {
	if err := p.Stop(); err != nil {
		return err
	}
	// only what flowcli made, by name
	gone := []string{filepath.Join(p.Dir, "flowark-api.jar"), filepath.Join(p.Dir, "web"), filepath.Join(p.Dir, "agent-venv"), p.logsDir(), p.dtctlConfig(), filepath.Join(p.Dir, "bin"), filepath.Join(p.Dir, "run")}
	if !keepData {
		gone = append(gone, filepath.Join(p.Dir, "data"))
	}
	if p.Releases != "" {
		gone = append(gone, p.Releases)
	}
	for _, path := range gone {
		if err := os.RemoveAll(path); err != nil {
			return err
		}
	}
	return nil
}
