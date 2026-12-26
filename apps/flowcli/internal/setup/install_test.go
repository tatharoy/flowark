package setup

import (
	"errors"
	"path/filepath"
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
)

type fakeCompose struct {
	source     string
	existing   docker.Existing
	removed    []bool // the keepData argument of every Remove
	removeErr  error
	prepared   []docker.Env
	fromSource []bool
	ups        int
	waits      int
	upErr      error
	waitErr    error
}

func (f *fakeCompose) Prepare(env docker.Env, fromSource bool) error {
	f.prepared = append(f.prepared, env)
	f.fromSource = append(f.fromSource, fromSource)
	return nil
}
func (f *fakeCompose) Existing() (docker.Existing, error) { return f.existing, nil }
func (f *fakeCompose) Remove(keepData bool) error {
	f.removed = append(f.removed, keepData)
	return f.removeErr
}
func (f *fakeCompose) SetSource(dir string)    { f.source = dir }
func (f *fakeCompose) Use(bool)                {}
func (f *fakeCompose) Up() error               { f.ups++; return f.upErr }
func (f *fakeCompose) WaitHealthy() error      { f.waits++; return f.waitErr }
func (f *fakeCompose) Stop() error             { return nil }
func (f *fakeCompose) Status() (string, error) { return "", nil }
func (f *fakeCompose) Logs(string) error       { return nil }
func (f *fakeCompose) WebURL() string          { return "http://localhost:5173" }
func (f *fakeCompose) APIURL() string          { return "http://localhost:8080" }
func (f *fakeCompose) Directory() string       { return "/home/x/.flowark/docker" }

func installRig(t *testing.T, a map[string]any) (*rig, *fakeCompose) {
	t.Helper()
	a["install.now"] = true
	r := newRig(t, a)
	f := &fakeCompose{}
	r.ctx.Env.Compose = f
	return r, f
}

func TestShouldNotStartAnythingWhenTheUserDeclines(t *testing.T) {
	a := dockerAnswers()
	r := newRig(t, a)
	f := &fakeCompose{}
	r.ctx.Env.Compose = f
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if f.ups != 0 || len(f.prepared) != 0 {
		t.Fatalf("nothing may start without a yes: %+v", f)
	}
	if !r.said("flowcli start whenever you are ready") {
		t.Errorf("said: %v", r.script.Said)
	}
}

func TestShouldInstallStartAndWaitWhenTheUserAgrees(t *testing.T) {
	r, f := installRig(t, dockerAnswers())
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if f.ups != 1 || f.waits != 1 || len(f.prepared) != 1 {
		t.Fatalf("calls: %+v", f)
	}
	env := f.prepared[0]
	if env.Values["FLOWARK_SECURITY_SECRET"] == "" || env.Values["FLOWARK_PG_PASSWORD"] == "" {
		t.Error("the secrets flowcli created are read back and written to the .env Compose reads")
	}
	if env.Values["FLOWARK_API_IMAGE"] != "ghcr.io/tatharoy/flowark-api:latest" {
		t.Errorf("images: %v", env.Values)
	}
	if f.fromSource[0] {
		t.Error("the released images were chosen")
	}
	if !r.said("Flowark is running: http://localhost:5173") {
		t.Errorf("said: %v", r.script.Said)
	}
	if !r.ctx.State.Bool("install.done") {
		t.Error("the installation is remembered")
	}
}

func TestShouldEndWithTheSecurityKeyNoteAfterInstalling(t *testing.T) {
	r, _ := installRig(t, dockerAnswers())
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	last := r.script.Said[len(r.script.Said)-1]
	if !strings.Contains(last, "About FLOWARK_SECURITY_SECRET") || !strings.Contains(last, "Back it up") {
		t.Errorf("last line: %q", last)
	}
	running := strings.Index(strings.Join(r.script.Said, "\n"), "Flowark is running")
	note := strings.Index(strings.Join(r.script.Said, "\n"), "About FLOWARK_SECURITY_SECRET")
	if running < 0 || running > note {
		t.Error("the note comes after the installation")
	}
}

func TestShouldAskForMissingKeysAfterFlowarkIsRunning(t *testing.T) {
	r, f := installRig(t, aiAnswers(nil))
	r.ctx.State.Set("install.now", true)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if _, ok := f.prepared[0].Values["ANTHROPIC_API_KEY"]; ok {
		t.Error("a key that is not stored yet must not be written as an empty value")
	}
	joined := strings.Join(r.script.Said, "\n")
	running := strings.LastIndex(joined, "Flowark is running")
	add := strings.LastIndex(joined, "Add what is still missing now, then run flowcli start")
	if running < 0 || add < running {
		t.Errorf("the keys are asked for after Flowark runs: running=%d add=%d", running, add)
	}
	if !strings.Contains(joined[add:], "flowcli secret set ANTHROPIC_API_KEY") {
		t.Errorf("said:\n%s", joined[add:])
	}
}

func TestShouldMoveTheApiAndDatabasePortsWhenAnotherProgramHoldsThem(t *testing.T) {
	r, f := installRig(t, dockerAnswers())
	busy := map[int]bool{8080: true, 5432: true, 5433: true}
	r.ctx.Env.PortFree = func(p int) bool { return !busy[p] }
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	env := f.prepared[0]
	if env.Values["FLOWARK_API_HOST_PORT"] != "8081" || env.Values["FLOWARK_PG_HOST_PORT"] != "5434" {
		t.Errorf("ports: %v", env.Values)
	}
	if !r.said("Port 8080 is used by another program, so the API will use 8081") {
		t.Errorf("the person is told: %v", r.script.Said)
	}
	if r.ctx.State.Str("docker.port.api") != "8081" {
		t.Error("the chosen port is remembered for the next start")
	}
}

func TestShouldRefuseToStartWhenTheWebPortIsTaken(t *testing.T) {
	r, f := installRig(t, dockerAnswers())
	r.ctx.Env.PortFree = func(p int) bool { return p != 5173 }
	err := r.run()
	if err == nil || !strings.Contains(err.Error(), "5173") {
		t.Fatalf("err = %v", err)
	}
	if f.ups != 0 {
		t.Error("nothing starts when the address cannot be used")
	}
}

func TestShouldReuseTheChosenPortsWithoutCheckingAgainOnTheNextStart(t *testing.T) {
	r, f := installRig(t, dockerAnswers())
	busy := map[int]bool{8080: true}
	r.ctx.Env.PortFree = func(p int) bool { return !busy[p] }
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	// the next start: the containers themselves hold the ports now
	r.ctx.Env.PortFree = func(int) bool { t.Fatal("ports must not be checked again after the first install"); return false }
	cat, _ := catalog.Load()
	if err := StartDocker(r.ctx, cat); err != nil {
		t.Fatal(err)
	}
	if f.prepared[1].Values["FLOWARK_API_HOST_PORT"] != "8081" {
		t.Errorf("second start: %v", f.prepared[1].Values)
	}
}

func TestShouldNotMarkItInstalledWhenStartingFails(t *testing.T) {
	r, f := installRig(t, dockerAnswers())
	f.upErr = errors.New("could not pull the images")
	err := r.run()
	if err == nil || !strings.Contains(err.Error(), "pull") {
		t.Fatalf("err = %v", err)
	}
	if r.ctx.State.Bool("install.done") || r.ctx.State.IsDone("install") {
		t.Error("a failed start is not an installation")
	}
	if f.waits != 0 {
		t.Error("there is nothing to wait for")
	}
}

func TestShouldBuildFromSourceWhenThatWasChosen(t *testing.T) {
	a := dockerAnswers()
	a["version"] = "source"
	a["version.sourcepath"] = "/work/flowark"
	r, f := installRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if !f.fromSource[0] {
		t.Error("the source build was chosen")
	}
	if filepath.ToSlash(f.source) != "/work/flowark" {
		t.Errorf("the build runs in the folder the person gave, not where flowcli was started: %q", f.source)
	}
	if _, ok := f.prepared[0].Values["FLOWARK_API_IMAGE"]; ok {
		t.Error("no released image is named for a source build")
	}
}

func TestShouldOnlyInstallForTheDockerTarget(t *testing.T) {
	a := dockerAnswers()
	a["target"] = "processes"
	a["database.kind"] = "h2"
	delete(a, "install.now")
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.asked("install.now") {
		t.Error("only the Docker target installs for now")
	}
	if !r.said("added in a later version") {
		t.Errorf("the other targets say what is missing: %v", r.script.Said)
	}
	last := r.script.Said[len(r.script.Said)-1]
	if !strings.Contains(last, "About FLOWARK_SECURITY_SECRET") {
		t.Errorf("the note still ends the run: %q", last)
	}
}

var _ steps.Compose = (*fakeCompose)(nil)
