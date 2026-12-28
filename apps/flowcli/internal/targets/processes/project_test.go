package processes

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

type build struct {
	dir  string
	argv []string
	env  []string
}

type fakeBuilder struct {
	builds []build
	fail   string // the command (its base name) that fails
	source string
}

func (f *fakeBuilder) RunLogged(dir string, env []string, log string, argv []string) error {
	f.builds = append(f.builds, build{dir, argv, env})
	line := strings.Join(argv, " ")
	_ = os.WriteFile(log, []byte("line one\nBUILD FAILED: boom\n"), 0o600)
	if f.fail != "" && strings.Contains(line, f.fail) {
		return errors.New("exit status 1")
	}
	switch {
	case strings.Contains(line, "bootJar"):
		lib := filepath.Join(f.source, "apps", "flowark-api-service", "build", "libs")
		_ = os.MkdirAll(lib, 0o755)
		_ = os.WriteFile(filepath.Join(lib, "flowark-api-service-0.1.0-plain.jar"), []byte("plain"), 0o600)
		_ = os.WriteFile(filepath.Join(lib, "flowark-api-service-0.1.0.jar"), []byte("JAR"), 0o600)
	case strings.Contains(line, "run build"):
		dist := filepath.Join(f.source, "apps", "flowark-web", "dist", "assets")
		_ = os.MkdirAll(dist, 0o755)
		_ = os.WriteFile(filepath.Join(dist, "..", "index.html"), []byte("<app>"), 0o600)
		_ = os.WriteFile(filepath.Join(dist, "a.js"), []byte("js"), 0o600)
	case strings.Contains(line, "sync"):
		for _, e := range env {
			if v, ok := strings.CutPrefix(e, "UV_PROJECT_ENVIRONMENT="); ok {
				_ = os.MkdirAll(filepath.Dir(venvPython(v)), 0o755)
				_ = os.WriteFile(venvPython(v), []byte("py"), 0o700)
			}
		}
	}
	return nil
}

type fakeProcs struct {
	started []Command
	alive   map[int]string // pid -> start mark
	killed  []int
	dies    string // a program that exits at once
	next    int
}

func (f *fakeProcs) Start(c Command) (Record, error) {
	f.next++
	pid := 100 + f.next
	f.started = append(f.started, c)
	_ = os.WriteFile(c.Log, []byte("Exception: port in use\n"), 0o600)
	if c.Name != f.dies {
		f.alive[pid] = fmt.Sprint("t", pid)
	}
	return Record{PID: pid, Started: fmt.Sprint("t", pid)}, nil
}
func (f *fakeProcs) Alive(r Record) bool { return f.alive[r.PID] == r.Started }
func (f *fakeProcs) Kill(r Record) error {
	f.killed = append(f.killed, r.PID)
	delete(f.alive, r.PID)
	return nil
}

func project(t *testing.T) (*Project, *fakeBuilder, *fakeProcs, Spec) {
	t.Helper()
	source := t.TempDir()
	b := &fakeBuilder{source: source}
	procs := &fakeProcs{alive: map[int]string{}}
	self := filepath.Join(t.TempDir(), "flowcli")
	if err := os.WriteFile(self, []byte("me"), 0o700); err != nil {
		t.Fatal(err)
	}
	p := &Project{
		Dir: filepath.Join(t.TempDir(), "processes"), Out: &strings.Builder{}, Builder: b, Procs: procs,
		Probe: func(string) error { return nil }, Sleep: func(time.Duration) {}, Timeout: time.Second,
		PortBusy: func(int) bool { return false }, Executable: func() (string, error) { return self, nil },
		Getenv: func(string) string { return "" },
	}
	p.SetSource(source)
	s := Spec{
		AI: true, Ports: Ports{API: 8080, Agent: 8090, Web: 5173}, DynatraceURL: "https://abc.apps.dynatrace.com",
		APIEnv:   map[string]string{"FLOWARK_SECURITY_SECRET": "s3cret-value"},
		AgentEnv: map[string]string{"ANTHROPIC_API_KEY": "s3cret-value"},
		Tools:    Tools{Java: filepath.Join("jdk", "bin", "java"), Node: filepath.Join("node", "node"), UV: "uv", Dtctl: filepath.Join("tools", "dtctl")},
	}
	return p, b, procs, s
}

func TestShouldBuildTheThreePartsFromTheSource(t *testing.T) {
	p, b, _, s := project(t)
	if p.Built(true) {
		t.Fatal("nothing is built yet")
	}
	if err := p.Build(s); err != nil {
		t.Fatal(err)
	}
	var lines []string
	for _, c := range b.builds {
		lines = append(lines, strings.Join(c.argv, " "))
		for _, e := range c.env {
			if strings.Contains(e, "s3cret-value") {
				t.Errorf("a build gets no secret: %s", e)
			}
		}
	}
	all := strings.Join(lines, "\n")
	for _, want := range []string{":apps:flowark-api-service:bootJar", " ci ", "run build", "sync --frozen --no-dev --extra anthropic"} {
		if !strings.Contains(all, want) {
			t.Errorf("missing %q in\n%s", want, all)
		}
	}
	if data, _ := os.ReadFile(p.jar()); string(data) != "JAR" {
		t.Errorf("the runnable jar is copied, not the plain one: %q", data)
	}
	if _, err := os.Stat(filepath.Join(p.webDir(), "assets", "a.js")); err != nil {
		t.Error(err)
	}
	if !p.Built(true) || !p.Built(false) {
		t.Error("everything is built")
	}
}

func TestShouldShowTheEndOfTheBuildLogWhenABuildFails(t *testing.T) {
	for _, step := range []string{"bootJar", " ci ", "run build", "sync"} {
		p, b, _, s := project(t)
		b.fail = step
		err := p.Build(s)
		if err == nil || !strings.Contains(err.Error(), "BUILD FAILED: boom") || !strings.Contains(err.Error(), filepath.Join(p.Dir, "logs", "build-")) {
			t.Errorf("%s: %v", step, err)
		}
	}
}

func TestShouldStartTheThreeProgramsAndStopOnlyThose(t *testing.T) {
	p, _, procs, s := project(t)
	if err := p.Build(s); err != nil {
		t.Fatal(err)
	}
	if err := p.Up(s); err != nil {
		t.Fatal(err)
	}
	var names []string
	for _, c := range procs.started {
		names = append(names, c.Name)
		if strings.Contains(strings.Join(c.Argv, " "), "s3cret-value") {
			t.Errorf("%s: a secret on the command line", c.Name)
		}
	}
	if strings.Join(names, ",") != "api,agent,web" {
		t.Fatalf("started %v", names)
	}
	agent := strings.Join(procs.started[1].Argv, " ")
	if !strings.Contains(agent, "--host 127.0.0.1 --port 8090") {
		t.Errorf("agent: %s", agent)
	}
	env := strings.Join(procs.started[1].Env, "\n")
	for _, want := range []string{"ANTHROPIC_API_KEY=s3cret-value", "FLOWARK_AGENT__DYNATRACE__BINARY=" + s.Tools.Dtctl, "FLOWARK_AGENT__DYNATRACE__CONFIG_FILE=" + p.dtctlConfig()} {
		if !strings.Contains(env, want) {
			t.Errorf("agent env misses %s", want)
		}
	}
	cfg, _ := os.ReadFile(p.dtctlConfig())
	for _, want := range []string{"environment: https://abc.apps.dynatrace.com", "safety-level: readonly", "token: ${DT_API_TOKEN}", "current-context: flowark"} {
		if !strings.Contains(string(cfg), want) {
			t.Errorf("dtctl config misses %q:\n%s", want, cfg)
		}
	}
	web := strings.Join(procs.started[2].Argv, " ")
	if !strings.Contains(web, "web-front --port 5173") || !strings.HasPrefix(procs.started[2].Argv[0], filepath.Join(p.Dir, "bin")) {
		t.Errorf("web: %s", web)
	}
	// no secret value in any file flowcli wrote
	_ = filepath.Walk(p.Dir, func(path string, info os.FileInfo, err error) error {
		if err == nil && !info.IsDir() {
			if data, _ := os.ReadFile(path); strings.Contains(string(data), "s3cret-value") {
				t.Errorf("secret in %s", path)
			}
		}
		return nil
	})
	out, err := p.Status()
	if err != nil || !strings.Contains(out, "api    running") || !strings.Contains(out, "http://localhost:5173") {
		t.Errorf("status: %v\n%s", err, out)
	}
	if p.WebURL() != "http://localhost:5173" || p.SavedPorts() != s.Ports {
		t.Errorf("remembered: %s %+v", p.WebURL(), p.SavedPorts())
	}
	// a new run of flowcli: the pid of the web front now belongs to another program
	procs.alive[103] = "another program"
	if err := p.Stop(); err != nil {
		t.Fatal(err)
	}
	if fmt.Sprint(procs.killed) != "[101 102]" {
		t.Errorf("killed %v", procs.killed)
	}
	out, _ = p.Status()
	if !strings.Contains(out, "stopped") || strings.Contains(out, "running") {
		t.Errorf("status after stop:\n%s", out)
	}
}

func TestShouldRunWithoutTheAgentAndWithoutDtctl(t *testing.T) {
	p, _, procs, s := project(t)
	s.AI = false
	if err := p.Build(s); err != nil {
		t.Fatal(err)
	}
	if err := p.Up(s); err != nil {
		t.Fatal(err)
	}
	if len(procs.started) != 2 {
		t.Errorf("started %v", procs.started)
	}

	p2, _, procs2, s2 := project(t)
	s2.Tools.Dtctl = ""
	_ = p2.Build(s2)
	if err := p2.Up(s2); err != nil {
		t.Fatal(err)
	}
	if strings.Contains(strings.Join(procs2.started[1].Env, "\n"), "DYNATRACE__CONFIG_FILE") {
		t.Error("no dtctl, no config")
	}
}

func TestShouldStopEverythingWhenAProgramExitsAtOnce(t *testing.T) {
	p, _, procs, s := project(t)
	_ = p.Build(s)
	procs.dies = "agent"
	p.Probe = func(string) error { return errors.New("refused") }
	err := p.Up(s)
	if err == nil || !strings.Contains(err.Error(), "agent stopped") || !strings.Contains(err.Error(), "port in use") || !strings.Contains(err.Error(), "agent.log") {
		t.Fatalf("err = %v", err)
	}
	if len(procs.alive) != 0 {
		t.Errorf("left running: %v", procs.alive)
	}
}

func TestShouldGiveUpWhenItNeverAnswers(t *testing.T) {
	p, _, procs, s := project(t)
	_ = p.Build(s)
	p.Probe = func(string) error { return errors.New("refused") }
	p.Timeout = -time.Second
	if err := p.Up(s); err == nil || !strings.Contains(err.Error(), "flowcli logs") {
		t.Fatalf("err = %v", err)
	}
	if len(procs.alive) != 0 {
		t.Error("nothing stays running")
	}
}

func TestShouldMoveBusyPorts(t *testing.T) {
	p, _, _, _ := project(t)
	busy := map[int]bool{8080: true, 5173: true, 5174: true}
	p.PortBusy = func(port int) bool { return busy[port] }
	got, err := p.FreePorts(Ports{API: 8080, Agent: 8090, Web: 5173})
	if err != nil || got != (Ports{API: 8081, Agent: 8090, Web: 5175}) {
		t.Fatalf("%+v %v", got, err)
	}
	got, _ = p.FreePorts(Ports{API: 8090, Agent: 8090, Web: 8090})
	if got.API == got.Agent || got.Agent == got.Web || got.API == got.Web {
		t.Errorf("three different ports: %+v", got)
	}
	p.PortBusy = func(int) bool { return true }
	if _, err := p.FreePorts(Ports{API: 8080, Agent: 8090, Web: 5173}); err == nil {
		t.Error("no free port")
	}
}

func TestShouldRemoveItsFilesAndKeepTheDataOnlyWhenAsked(t *testing.T) {
	for _, keep := range []bool{true, false} {
		p, _, _, s := project(t)
		if e, err := p.Existing(); err != nil || e.Any() {
			t.Fatalf("nothing before: %+v %v", e, err)
		}
		_ = p.Build(s)
		data := filepath.Join(p.Dir, "data", "flowark.mv.db")
		_ = os.MkdirAll(filepath.Dir(data), 0o700)
		_ = os.WriteFile(data, []byte("d"), 0o600)
		_ = p.Up(s)
		e, _ := p.Existing()
		if len(e.Containers) != 4 || !strings.Contains(e.Volume, "data") {
			t.Fatalf("existing = %+v", e)
		}
		if err := p.Remove(keep); err != nil {
			t.Fatal(err)
		}
		_, err := os.Stat(data)
		if keep != (err == nil) {
			t.Errorf("keep=%v: data %v", keep, err)
		}
		if p.Built(true) {
			t.Error("the built files are gone")
		}
	}
}

func TestShouldShowTheEndOfTheLogs(t *testing.T) {
	p, _, _, s := project(t)
	_ = p.Build(s)
	_ = p.Up(s)
	out := p.Out.(*strings.Builder)
	out.Reset()
	if err := p.Logs("api"); err != nil || !strings.Contains(out.String(), "port in use") {
		t.Errorf("%v %q", err, out.String())
	}
	out.Reset()
	if err := p.Logs(""); err != nil || !strings.Contains(out.String(), "==== agent ====") {
		t.Errorf("%v %q", err, out.String())
	}
	if err := p.Logs("db"); err == nil {
		t.Error("there is no db program")
	}
}

func TestShouldPrependTheToolFoldersToThePath(t *testing.T) {
	got := mergeEnv([]string{"Path=C:\\w", "A=1"}, map[string]string{"A": "2", "B": "3"}, []string{"x"}, true)
	want := "A=2|B=3|Path=x" + string(os.PathListSeparator) + "C:\\w"
	if strings.Join(got, "|") != want {
		t.Errorf("%v", got)
	}
}
