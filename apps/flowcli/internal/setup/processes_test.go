package setup

import (
	"errors"
	"os"
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/prereq"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/processes"
	"gopkg.in/yaml.v3"
)

// fakeLocal records what setup asks the programs installation to do.
type fakeLocal struct {
	source   string
	saved    processes.Ports
	busy     map[int]bool
	built    bool
	builds   []processes.Spec
	ups      []processes.Spec
	stops    int
	upErr    error
	existing docker.Existing
	removed  []bool
	calls    []string
}

func (f *fakeLocal) SetSource(d string)          { f.source = d }
func (f *fakeLocal) SavedPorts() processes.Ports { return f.saved }
func (f *fakeLocal) FreePorts(w processes.Ports) (processes.Ports, error) {
	for _, p := range []*int{&w.API, &w.Agent, &w.Web} {
		for f.busy[*p] {
			*p++
		}
	}
	return w, nil
}
func (f *fakeLocal) Built(bool) bool { return f.built }
func (f *fakeLocal) Build(s processes.Spec) error {
	f.calls = append(f.calls, "build")
	f.builds = append(f.builds, s)
	f.built = true
	return nil
}
func (f *fakeLocal) Up(s processes.Spec) error {
	f.calls = append(f.calls, "up")
	f.ups = append(f.ups, s)
	f.saved = s.Ports
	return f.upErr
}
func (f *fakeLocal) Stop() error                        { f.calls = append(f.calls, "stop"); f.stops++; return nil }
func (f *fakeLocal) Status() (string, error)            { return "", nil }
func (f *fakeLocal) Logs(string) error                  { return nil }
func (f *fakeLocal) WebURL() string                     { return "http://localhost:5173" }
func (f *fakeLocal) Directory() string                  { return "/x/processes" }
func (f *fakeLocal) Existing() (docker.Existing, error) { return f.existing, nil }
func (f *fakeLocal) Remove(keep bool) error             { f.removed = append(f.removed, keep); return nil }

type fakeCLIs struct {
	present     map[string]string
	unpublished map[string]bool
	installed   []string
	fail        error
}

func (f *fakeCLIs) Find(id string) (string, string, bool) {
	p, ok := f.present[id]
	return p, "0.40.0", ok
}
func (f *fakeCLIs) Pinned(id string) (string, bool) { return "0.40.0", !f.unpublished[id] }
func (f *fakeCLIs) Install(id string) (string, error) {
	if f.fail != nil {
		return "", f.fail
	}
	f.installed = append(f.installed, id)
	f.present[id] = "/tools/" + id
	return "/tools/" + id, nil
}
func (f *fakeCLIs) Directory() string { return "/x/tools" }

// exampleAnswers is testdata/answers-processes.yaml, so the file stays a complete, working replay.
func exampleAnswers(t *testing.T) map[string]any {
	t.Helper()
	data, err := os.ReadFile("../../testdata/answers-processes.yaml")
	if err != nil {
		t.Fatal(err)
	}
	m := map[string]any{}
	if err := yaml.Unmarshal(data, &m); err != nil {
		t.Fatal(err)
	}
	return m
}

func programsRig(t *testing.T, answers map[string]any) (*rig, *fakeLocal, *fakeCLIs) {
	t.Helper()
	r := newRig(t, answers)
	local := &fakeLocal{busy: map[int]bool{}}
	clis := &fakeCLIs{present: map[string]string{}, unpublished: map[string]bool{}}
	r.ctx.Env.Local, r.ctx.Env.CLIs, r.ctx.Env.GOOS = local, clis, "windows"
	r.env["ANTHROPIC_API_KEY"] = "sk-ant-api03-abcdefghijkl"
	r.env["FLOWARK_DT_URL"] = "https://abc.live.dynatrace.com"
	r.env["FLOWARK_DT_READ_TOKEN"] = "dt0s16.ABCDEFGH.0123456789abcdef"
	r.ctx.Env.Resolver.EnvFile = r.ctx.Env.EnvFile.Path
	for k, v := range r.env {
		t.Setenv(k, v)
	}
	return r, local, clis
}

func TestShouldSetUpBuildAndStartFromTheExampleAnswers(t *testing.T) {
	r, local, clis := programsRig(t, exampleAnswers(t))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if strings.Join(clis.installed, ",") != "dtctl" {
		t.Errorf("installed %v", clis.installed)
	}
	if strings.Join(local.calls, ",") != "stop,build,up" {
		t.Errorf("calls %v", local.calls)
	}
	up := local.ups[0]
	if up.Tools.Dtctl != "/tools/dtctl" || up.DynatraceURL != "https://abc.apps.dynatrace.com" || len(up.Missing) != 0 {
		t.Errorf("spec: %+v missing %v", up.Tools, up.Missing)
	}
	if up.AgentEnv["ANTHROPIC_API_KEY"] == "" || up.AgentEnv["FLOWARK_DT_READ_TOKEN"] == "" || up.APIEnv["SPRING_PROFILES_ACTIVE"] != "h2-file" {
		t.Errorf("env is incomplete")
	}
	if !r.ctx.State.Bool("install.done") || !r.said("Flowark is running: http://localhost:5173") {
		t.Errorf("said %v", r.script.Said)
	}
	// only references and names on disk and on screen
	saved, _ := os.ReadFile(r.ctx.State.Path())
	for _, v := range []string{r.env["ANTHROPIC_API_KEY"], r.env["FLOWARK_DT_READ_TOKEN"], up.APIEnv["FLOWARK_SECURITY_SECRET"]} {
		if strings.Contains(string(saved), v) || r.said(v) {
			t.Error("a secret value in the state or on screen")
		}
	}
}

func TestShouldRunWithoutDtctlWhenTheDownloadIsDeclinedOrFails(t *testing.T) {
	cases := []struct {
		name  string
		setup func(a map[string]any, c *fakeCLIs)
		want  string
	}{
		{"declined", func(a map[string]any, c *fakeCLIs) { a["tools.install.dtctl"] = false }, "cannot read Dynatrace"},
		{"failed", func(_ map[string]any, c *fakeCLIs) { c.fail = errors.New("checksum mismatch") }, "checksum mismatch"},
		{"unpublished", func(_ map[string]any, c *fakeCLIs) { c.unpublished["dtctl"] = true }, "not published"},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			a := exampleAnswers(t)
			r, local, clis := programsRig(t, a)
			c.setup(a, clis)
			if err := r.run(); err != nil {
				t.Fatal(err)
			}
			if len(local.ups) != 1 || local.ups[0].Tools.Dtctl != "" {
				t.Fatalf("Flowark still runs, without dtctl: %+v", local.ups)
			}
			if !r.said(c.want) || !r.said("AI Assist cannot read Dynatrace: dtctl is not installed") {
				t.Errorf("said %v", r.script.Said)
			}
		})
	}
}

func TestShouldNotAskWhenTheToolIsThereOrNotChosen(t *testing.T) {
	a := exampleAnswers(t)
	r, _, clis := programsRig(t, a)
	clis.present["dtctl"] = "/usr/bin/dtctl"
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.asked("tools.install.dtctl") || r.asked("tools.install.pup") {
		t.Errorf("asked %v", r.script.Asked)
	}
}

func TestShouldOfferPupForDatadogAndSaySplunkctlIsNotSetUp(t *testing.T) {
	a := exampleAnswers(t)
	a["ai.tools.logs"] = []string{"datadog", "splunk"}
	a["ai.tools.apm"] = []string{}
	a["ai.FLOWARK_DD_SITE"] = "datadoghq.eu"
	a["ai.FLOWARK_SPLUNK_URL"] = "https://splunk.example.com:8089"
	a["tools.install.pup"] = true
	r, local, clis := programsRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if strings.Join(clis.installed, ",") != "pup" || local.ups[0].Tools.Pup != "/tools/pup" {
		t.Errorf("installed %v, %+v", clis.installed, local.ups[0].Tools)
	}
	if !r.said("flowcli does not set up splunkctl") {
		t.Errorf("said %v", r.script.Said)
	}
	if !r.said("flowcli secret set") && len(local.ups[0].Missing) == 0 {
		t.Error("the Datadog keys are still to add")
	}
}

func TestShouldAskForTheSourceBecauseThereIsNoDownloadYet(t *testing.T) {
	a := exampleAnswers(t)
	a["install.now"] = false
	r, local, _ := programsRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	q := r.script.Questions["version"]
	if !q.Options[0].Disabled || q.Default != "source" || !r.said("no ready-made download") || r.said("releases/latest") {
		t.Errorf("%+v %v", q, r.script.Said)
	}
	if len(local.calls) != 0 {
		t.Error("nothing is built or started without a yes")
	}
}

func TestShouldCheckTheJdkAndNodeForPrograms(t *testing.T) {
	for _, id := range []string{prereq.JDK, prereq.Node, prereq.UV} {
		a := exampleAnswers(t)
		r, _, _ := programsRig(t, a)
		r.tools.status[id] = prereq.Status{Detail: id + " was not found."}
		r.tools.canInstall[id] = true
		if err := r.run(); err != nil {
			t.Fatal(err)
		}
		if strings.Join(r.tools.installed, ",") != id {
			t.Errorf("%s: installed %v", id, r.tools.installed)
		}
	}
}

func TestShouldUseSqliteWhenChosenAndKeepItUnderFlowcli(t *testing.T) {
	a := exampleAnswers(t)
	a["database.kind"] = "sqlite"
	r, local, _ := programsRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if got := local.ups[0].APIEnv["SPRING_PROFILES_ACTIVE"]; got != "sqlite" {
		t.Errorf("profile %q", got)
	}
	if r.script.Questions["database.kind"].Default != "h2" || !r.said("survives restarts") {
		t.Error("a file is the default, and the person is told where it is")
	}
}

func TestShouldOnlyAcceptAnAddressOnThisMachine(t *testing.T) {
	for _, address := range []string{"http://flowark.example.com:5173", "https://localhost:5173", "http://localhost"} {
		a := exampleAnswers(t)
		a["security.cors"] = address
		r, _, _ := programsRig(t, a)
		if err := r.run(); err == nil || !strings.Contains(err.Error(), "on this machine only") {
			t.Errorf("%s: %v", address, err)
		}
	}
}

func TestShouldMoveBusyPortsAndKeepTheAddressInStep(t *testing.T) {
	a := exampleAnswers(t)
	r, local, _ := programsRig(t, a)
	local.busy = map[int]bool{8080: true, 5173: true}
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if local.ups[0].Ports != (processes.Ports{API: 8081, Agent: 8090, Web: 5174}) {
		t.Errorf("ports %+v", local.ups[0].Ports)
	}
	if r.ctx.State.Str("security.cors") != "http://localhost:5174" || local.ups[0].APIEnv["FLOWARK_CORS_ALLOWED_ORIGINS"] != "http://localhost:5174" {
		t.Errorf("address %s", r.ctx.State.Str("security.cors"))
	}
}

func TestShouldNotBuildAgainOnALaterStartUnlessAsked(t *testing.T) {
	r, local, _ := programsRig(t, exampleAnswers(t))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	cat := mustCatalog(t)
	local.calls = nil
	if err := Start(r.ctx, cat); err != nil {
		t.Fatal(err)
	}
	if strings.Join(local.calls, ",") != "stop,up" {
		t.Errorf("a start stops what runs and starts again: %v", local.calls)
	}
	local.calls = nil
	if err := StartProcesses(r.ctx, cat, true); err != nil {
		t.Fatal(err)
	}
	if strings.Join(local.calls, ",") != "stop,build,up" {
		t.Errorf("%v", local.calls)
	}
}

func TestShouldNotCountItInstalledWhenItDoesNotStart(t *testing.T) {
	r, local, _ := programsRig(t, exampleAnswers(t))
	local.upErr = errors.New("the api stopped")
	if err := r.run(); err == nil || !strings.Contains(err.Error(), "the api stopped") {
		t.Fatalf("err = %v", err)
	}
	if r.ctx.State.Bool("install.done") || r.ctx.State.IsDone("install") {
		t.Error("a failed start is not an installation")
	}
}

func TestShouldRemoveTheProgramsWhenTheEarlierSetupIsDeleted(t *testing.T) {
	r, local, _ := programsRig(t, exampleAnswers(t))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	local.existing = docker.Existing{Containers: []string{"Flowark built in /x/processes"}, Volume: "/x/processes/data (the database files)"}
	r.script.Answers["existing.action"] = "delete"
	r.script.Answers["existing.keepdata"] = true
	res, err := HandleExisting(r.ctx, false)
	if err != nil || !res.Proceed {
		t.Fatalf("%+v %v", res, err)
	}
	if len(local.removed) != 1 || !local.removed[0] {
		t.Errorf("removed %v", local.removed)
	}
	if _, kept := r.ctx.State.Secrets["FLOWARK_SECURITY_SECRET"]; !kept {
		t.Error("the data needs the security key")
	}
}

var _ steps.Local = (*fakeLocal)(nil)
var _ steps.Local = (*processes.Project)(nil)
var _ prompt.Prompter = (*prompt.Scripted)(nil)
