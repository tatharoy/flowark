package setup

import (
	"errors"
	"path/filepath"
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prereq"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/kube"
)

type fakeKube struct {
	running    bool
	started    int
	startErr   error
	existing   docker.Existing
	removed    []bool
	prepared   []kube.Spec
	fromSource []bool
	source     string
	ups        int
	waits      int
	upErr      error
}

func (f *fakeKube) Prepare(spec kube.Spec, fromSource bool) error {
	f.prepared = append(f.prepared, spec)
	f.fromSource = append(f.fromSource, fromSource)
	return nil
}
func (f *fakeKube) SetSource(dir string) { f.source = dir }
func (f *fakeKube) Use(bool)             {}
func (f *fakeKube) ClusterRunning() bool { return f.running }
func (f *fakeKube) StartCluster() error {
	f.started++
	f.running = f.startErr == nil
	return f.startErr
}
func (f *fakeKube) Up() error                          { f.ups++; return f.upErr }
func (f *fakeKube) WaitHealthy() error                 { f.waits++; return nil }
func (f *fakeKube) Stop() error                        { return nil }
func (f *fakeKube) Status() (string, error)            { return "", nil }
func (f *fakeKube) Logs(string) error                  { return nil }
func (f *fakeKube) WebURL() string                     { return "http://localhost:5173" }
func (f *fakeKube) Directory() string                  { return "/home/x/.flowark/minikube" }
func (f *fakeKube) Existing() (docker.Existing, error) { return f.existing, nil }
func (f *fakeKube) Remove(keepData bool) error {
	f.removed = append(f.removed, keepData)
	return nil
}

var _ steps.Kube = (*fakeKube)(nil)

func minikubeAnswers() map[string]any {
	a := dockerAnswers()
	a["target"] = "minikube"
	return a
}

func kubeRig(t *testing.T, a map[string]any, running bool) (*rig, *fakeKube) {
	t.Helper()
	a["install.now"] = true
	r := newRig(t, a)
	k := &fakeKube{running: running}
	r.ctx.Env.Kube = k
	return r, k
}

func TestShouldOfferMinikubeAsALocalWay(t *testing.T) {
	r := newRig(t, minikubeAnswers())
	_ = r.run()
	for _, o := range r.script.Questions["target"].Options {
		if o.Value == "minikube" && o.Disabled {
			t.Error("minikube is built now and must be selectable")
		}
	}
}

func TestShouldCheckWhatMinikubeNeeds(t *testing.T) {
	r := newRig(t, minikubeAnswers())
	r.tools.status["helm"] = prereq.Status{Detail: "HELM was not found."}
	r.tools.canInstall["helm"] = true
	a := minikubeAnswers()
	a["prereq.install.helm"] = true
	r2 := newRig(t, a)
	r2.tools.status["helm"] = prereq.Status{Detail: "HELM was not found."}
	r2.tools.canInstall["helm"] = true
	if err := r2.run(); err != nil {
		t.Fatal(err)
	}
	if len(r2.tools.installed) != 1 || r2.tools.installed[0] != "helm" {
		t.Errorf("installed = %v", r2.tools.installed)
	}
	_ = r
}

func TestShouldSayThatMinikubeKeepsASqliteVolumeAndAskNoDatabaseQuestion(t *testing.T) {
	r := newRig(t, minikubeAnswers())
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.asked("database.kind") || r.asked("database.type") {
		t.Error("no database question in minikube")
	}
	if !r.said("SQLite database on a volume") || !strings.Contains(r.ctx.State.Str("database.type"), "sqlite") {
		t.Errorf("said: %v type=%q", r.script.Said, r.ctx.State.Str("database.type"))
	}
	if _, ok := r.ctx.State.Secrets["FLOWARK_PG_PASSWORD"]; ok {
		t.Error("SQLite needs no database password")
	}
	if _, ok := r.ctx.State.Secrets["FLOWARK_SECURITY_SECRET"]; !ok {
		t.Error("the security key is still created")
	}
}

func TestShouldNotOfferThePostgresImageInMinikubeButTheRegistry(t *testing.T) {
	a := minikubeAnswers()
	a["mirrors.use"] = true
	a["mirrors.groups"] = []string{"images"}
	a["mirrors.registry"] = "art.example.com/docker/flowark"
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.asked("mirrors.FLOWARK_POSTGRES_IMAGE") || !r.asked("mirrors.registry") {
		t.Errorf("minikube pulls the Flowark images, not PostgreSQL: %v", r.script.Asked)
	}
}

func TestShouldOnlyListTheSourceGroupsForASourceBuildInMinikube(t *testing.T) {
	a := minikubeAnswers()
	a["version"] = "source"
	a["version.sourcepath"] = "/work/flowark"
	a["mirrors.use"] = true
	a["mirrors.groups"] = []string{}
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if got := strings.Join(values(r.script.Questions["mirrors.groups"].Options), ","); got != "base,packages" {
		t.Errorf("a source build in minikube replaces base images and download sites: %s", got)
	}
}

func TestShouldInstallInMinikubeWhenTheUserAgrees(t *testing.T) {
	r, k := kubeRig(t, minikubeAnswers(), true)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if k.ups != 1 || k.waits != 1 || len(k.prepared) != 1 || k.started != 0 {
		t.Fatalf("calls: %+v", k)
	}
	if k.prepared[0].Secrets == "" || !strings.Contains(k.prepared[0].Secrets, "FLOWARK_SECURITY_SECRET") {
		t.Errorf("the security key goes into a Secret:\n%s", k.prepared[0].Secrets)
	}
	if k.fromSource[0] {
		t.Error("the released images were chosen")
	}
	if !r.said("Flowark is running: http://localhost:5173") || !r.said("port-forward") {
		t.Errorf("said: %v", r.script.Said)
	}
	if !r.ctx.State.Bool("install.done") {
		t.Error("remembered")
	}
	last := r.script.Said[len(r.script.Said)-1]
	if !strings.Contains(last, "About FLOWARK_SECURITY_SECRET") {
		t.Errorf("the security key note still ends the run: %q", last)
	}
}

func TestShouldNotStartAnythingInMinikubeWhenDeclined(t *testing.T) {
	a := minikubeAnswers()
	r := newRig(t, a)
	k := &fakeKube{}
	r.ctx.Env.Kube = k
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if k.ups != 0 || k.started != 0 || len(k.prepared) != 0 {
		t.Errorf("nothing may start without a yes: %+v", k)
	}
}

func TestShouldAskBeforeStartingMinikube(t *testing.T) {
	a := minikubeAnswers()
	a["minikube.start"] = true
	r, k := kubeRig(t, a, false)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if k.started != 1 || k.ups != 1 {
		t.Errorf("minikube is started after the yes, then Flowark: %+v", k)
	}
	if !strings.Contains(r.script.Questions["minikube.start"].Title, "minikube start --cpus 4 --memory 6g") {
		t.Errorf("the command is shown: %q", r.script.Questions["minikube.start"].Title)
	}

	b := minikubeAnswers()
	b["minikube.start"] = false
	r2, k2 := kubeRig(t, b, false)
	err := r2.run()
	if err == nil || !strings.Contains(err.Error(), "minikube is not running") || k2.started != 0 || k2.ups != 0 {
		t.Fatalf("declining stops the install: err=%v %+v", err, k2)
	}
}

func TestShouldReportWhenMinikubeCannotStart(t *testing.T) {
	a := minikubeAnswers()
	a["minikube.start"] = true
	r, k := kubeRig(t, a, false)
	k.startErr = errors.New("exit status 1")
	if err := r.run(); err == nil || !strings.Contains(err.Error(), "could not start minikube") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldBuildFromSourceInMinikubeInTheGivenFolder(t *testing.T) {
	a := minikubeAnswers()
	a["version"] = "source"
	a["version.sourcepath"] = "/work/flowark"
	r, k := kubeRig(t, a, true)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if !k.fromSource[0] || filepath.ToSlash(k.source) != "/work/flowark" {
		t.Errorf("source=%v folder=%q", k.fromSource, k.source)
	}
	if !r.said("Building the images from source and loading them into minikube") {
		t.Errorf("said: %v", r.script.Said)
	}
}

func TestShouldRefuseToInstallWhenThePortForwardPortIsTaken(t *testing.T) {
	r, k := kubeRig(t, minikubeAnswers(), true)
	r.ctx.Env.PortFree = func(p int) bool { return p != 5173 }
	err := r.run()
	if err == nil || !strings.Contains(err.Error(), "5173") || k.ups != 0 {
		t.Fatalf("err=%v %+v", err, k)
	}
}

func TestShouldAskForMissingKeysAfterFlowarkRunsInMinikube(t *testing.T) {
	a := aiAnswers(map[string]any{"target": "minikube"})
	r, k := kubeRig(t, a, true)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if len(k.prepared[0].Missing) == 0 {
		t.Fatalf("keys are still to add: %+v", k.prepared[0])
	}
	joined := strings.Join(r.script.Said, "\n")
	run := strings.LastIndex(joined, "Flowark is running")
	add := strings.LastIndex(joined, "Add what is still missing now (step by step: ")
	if run < 0 || add < run || !strings.Contains(joined[add:], "flowcli secret set ANTHROPIC_API_KEY") {
		t.Errorf("said:\n%s", joined)
	}
}

func TestShouldStartAndApplyChangesWithStartForMinikube(t *testing.T) {
	r, k := kubeRig(t, minikubeAnswers(), true)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	cat, _ := catalog.Load()
	if err := Start(r.ctx, cat); err != nil {
		t.Fatal(err)
	}
	if k.ups != 2 || len(k.prepared) != 2 {
		t.Errorf("start installs again: %+v", k)
	}
}

func TestShouldFindAnEarlierMinikubeSetupAndRemoveItToo(t *testing.T) {
	r, k := kubeRig(t, minikubeAnswers(), true)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	k.existing = docker.Existing{Containers: []string{"Helm release flowark in the minikube namespace flowark"}, Volume: "flowark-api-data (volume claim in minikube)"}
	r.script.Said = nil
	r.script.Answers["existing.action"] = "delete"
	r.script.Answers["existing.keepdata"] = false
	r.script.Answers["existing.sure"] = true
	res, err := HandleExisting(r.ctx, false)
	if err != nil || !res.Proceed {
		t.Fatalf("%+v %v", res, err)
	}
	if len(k.removed) != 1 || k.removed[0] != false {
		t.Errorf("minikube is cleaned too: %v", k.removed)
	}
	for _, want := range []string{"Helm release flowark", "flowark-api-data", "Removed Flowark from minikube"} {
		if !r.said(want) {
			t.Errorf("missing %q: %v", want, r.script.Said)
		}
	}
}

func TestShouldTellWhichReferenceToTypeInFlowarkForAToolCredential(t *testing.T) {
	r := newRig(t, aiAnswers(map[string]any{"ai.FLOWARK_DT_READ_TOKEN": ""}))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if !r.said("env:FLOWARK_DT_READ_TOKEN") || !r.said("Settings > Connectors") {
		t.Errorf("said: %v", r.script.Said)
	}
}

func TestShouldAskAgainWhenNoToolIsTicked(t *testing.T) {
	a := aiAnswers(nil)
	a["ai.notools"] = false
	a["ai.tools.logs"] = prompt.Seq{[]string{}, []string{"dynatrace"}}
	a["ai.tools.apm"] = []string{}
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if got := r.ctx.State.List("ai.tools"); len(got) != 1 || got[0] != "dynatrace" {
		t.Errorf("the second round picks Dynatrace: %v", got)
	}
}

func TestShouldPointToTheSecretsPageAndSayNoAdminRightsAreNeeded(t *testing.T) {
	r := newRig(t, aiAnswers(map[string]any{"ai.FLOWARK_DT_READ_TOKEN": ""}))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if !r.said("/add-secrets.html") || !r.said("no administrator rights needed") {
		t.Errorf("said: %v", r.script.Said)
	}
	help := r.script.Questions["secrets.store"].Help
	if !strings.Contains(help, "administrator rights") || !strings.Contains(help, ".env") {
		t.Errorf("the choice explains admin rights: %q", help)
	}
}
