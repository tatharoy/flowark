package kube

import (
	"errors"
	"io/fs"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"time"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
	"gopkg.in/yaml.v3"
)

func cat(t *testing.T) *catalog.Catalog {
	t.Helper()
	c, err := catalog.Load()
	if err != nil {
		t.Fatal(err)
	}
	return c
}

func baseState(t *testing.T) *state.State {
	t.Helper()
	s, _ := state.Load(filepath.Join(t.TempDir(), "state.yaml"))
	s.Set("target", "minikube")
	s.Set("version.source", "release")
	s.Set("security.cors", "http://localhost:5173")
	s.Set("security.seed", true)
	_ = s.SetSecretRef(SecurityKey, "keychain:flowark/"+SecurityKey)
	return s
}

func resolver(values map[string]string) func(string) (string, error) {
	return func(ref string) (string, error) {
		if v, ok := values[ref]; ok {
			return v, nil
		}
		return "", errors.New("not stored")
	}
}

var securityOnly = map[string]string{"keychain:flowark/" + SecurityKey: "key-value-1"}

func values(t *testing.T, spec Spec) map[string]any {
	t.Helper()
	m := map[string]any{}
	if err := yaml.Unmarshal([]byte(spec.Values), &m); err != nil {
		t.Fatalf("values are not YAML: %v\n%s", err, spec.Values)
	}
	return m
}

func sub(m map[string]any, keys ...string) map[string]any {
	for _, k := range keys {
		next, _ := m[k].(map[string]any)
		if next == nil {
			return map[string]any{}
		}
		m = next
	}
	return m
}

// ---- the values and the Secrets -------------------------------------------------------------------------------------------------

func TestShouldPullTheReleasedImagesFromTheRegistry(t *testing.T) {
	spec, err := BuildSpec(Inputs{State: baseState(t), Catalog: cat(t), Resolve: resolver(securityOnly)})
	if err != nil {
		t.Fatal(err)
	}
	img := sub(values(t, spec), "image")
	if img["registry"] != "ghcr.io/tatharoy" || img["tag"] != "latest" || img["pullPolicy"] != "Always" {
		t.Errorf("image = %v", img)
	}
}

func TestShouldPullFromTheCompanyRegistryWhenGiven(t *testing.T) {
	s := baseState(t)
	s.Set("mirrors.registry", "art.example.com/docker-remote/flowark/")
	spec, _ := BuildSpec(Inputs{State: s, Catalog: cat(t), Resolve: resolver(securityOnly)})
	if got := sub(values(t, spec), "image")["registry"]; got != "art.example.com/docker-remote/flowark" {
		t.Errorf("registry = %v", got)
	}
}

func TestShouldUseTheLocallyBuiltImagesForASourceBuild(t *testing.T) {
	s := baseState(t)
	s.Set("version.source", "source")
	spec, _ := BuildSpec(Inputs{State: s, Catalog: cat(t), Resolve: resolver(securityOnly)})
	img := sub(values(t, spec), "image")
	if img["tag"] != "local" || img["pullPolicy"] != "Never" || img["registry"] != nil {
		t.Errorf("image = %v", img)
	}
}

func TestShouldSetTheAddressTheDemoDataAndTheExistingSecurityKey(t *testing.T) {
	s := baseState(t)
	s.Set("security.cors", "http://localhost:5180")
	s.Set("security.seed", false)
	spec, _ := BuildSpec(Inputs{State: s, Catalog: cat(t), Resolve: resolver(securityOnly)})
	v := values(t, spec)
	api := sub(v, "api")
	if api["seed"] != false {
		t.Errorf("seed = %v", api["seed"])
	}
	if cors, _ := api["corsAllowedOrigins"].([]any); len(cors) != 1 || cors[0] != "http://localhost:5180" {
		t.Errorf("cors = %v", api["corsAllowedOrigins"])
	}
	if sec := sub(v, "api", "securitySecret"); sec["existingSecret"] != SecurityName || sec["key"] != SecurityKey {
		t.Errorf("security secret = %v", sec)
	}
	if sub(v, "ingress")["enabled"] != false {
		t.Error("no ingress: the app is reached through a port-forward")
	}
	if spec.WebPort != 5180 {
		t.Errorf("web port = %d", spec.WebPort)
	}
}

func TestShouldPassTheAiAnswersToTheAgent(t *testing.T) {
	s := baseState(t)
	s.Set("ai.enabled", true)
	s.Set("ai.llm", "anthropic")
	s.Set("ai.loglevel", "metadata")
	s.Set("ai.FLOWARK_DT_URL", "https://abc12345.apps.dynatrace.com")
	s.Set("ai.FLOWARK_DD_SITE", "datadoghq.eu")
	s.Set("ai.FLOWARK_SPLUNK_URL", "https://splunk.example.com:8089")
	spec, _ := BuildSpec(Inputs{State: s, Catalog: cat(t), Resolve: resolver(securityOnly)})
	agent := sub(values(t, spec), "agent")
	if agent["enabled"] != true || agent["logLevel"] != "metadata" ||
		sub(agent, "dynatrace")["environmentUrl"] != "https://abc12345.apps.dynatrace.com" ||
		sub(agent, "datadog")["site"] != "datadoghq.eu" || sub(agent, "splunk")["url"] != "https://splunk.example.com:8089" {
		t.Errorf("agent = %v", agent)
	}
}

func TestShouldNotStartTheAgentWhenAiAssistIsOff(t *testing.T) {
	s := baseState(t)
	s.Set("ai.enabled", false)
	s.Set("ai.FLOWARK_DT_URL", "https://stale.example.com")
	spec, _ := BuildSpec(Inputs{State: s, Catalog: cat(t), Resolve: resolver(securityOnly)})
	agent := sub(values(t, spec), "agent")
	if agent["enabled"] != false || agent["dynatrace"] != nil {
		t.Errorf("agent = %v", agent)
	}
}

func TestShouldPointTheAgentAtAGatewayAndItsKey(t *testing.T) {
	s := baseState(t)
	s.Set("ai.enabled", true)
	s.Set("ai.llm", "gateway")
	s.Set("llm.FLOWARK_AGENT__LLM__GATEWAY__URL", "https://llm.example.com/v1")
	spec, _ := BuildSpec(Inputs{State: s, Catalog: cat(t), Resolve: resolver(securityOnly)})
	agent := sub(values(t, spec), "agent")
	if sub(agent, "llm")["route"] != "gateway" || sub(agent, "llm", "gateway")["url"] != "https://llm.example.com/v1" {
		t.Errorf("llm = %v", agent["llm"])
	}
	if sub(agent, "secrets", "keys")["anthropicApiKey"] != "FLOWARK_AGENT_GATEWAY_KEY" {
		t.Errorf("the chart reads the model key from this name: %v", agent["secrets"])
	}
}

func TestShouldPutOnlyStoredKeysInTheSecretsAndReportTheRest(t *testing.T) {
	s := baseState(t)
	_ = s.SetSecretRef("ANTHROPIC_API_KEY", "keychain:flowark/ANTHROPIC_API_KEY")
	_ = s.SetSecretRef("FLOWARK_DT_READ_TOKEN", "keychain:flowark/FLOWARK_DT_READ_TOKEN")
	_ = s.SetSecretRef("FLOWARK_PG_PASSWORD", "keychain:flowark/FLOWARK_PG_PASSWORD") // left from a Docker setup: not used here
	res := map[string]string{
		"keychain:flowark/" + SecurityKey:      "key-value-1",
		"keychain:flowark/ANTHROPIC_API_KEY":   "sk-ant-secret",
		"keychain:flowark/FLOWARK_PG_PASSWORD": "pg-secret",
	}
	spec, err := BuildSpec(Inputs{State: s, Catalog: cat(t), Resolve: resolver(res)})
	if err != nil {
		t.Fatal(err)
	}
	if len(spec.Missing) != 1 || spec.Missing[0] != "FLOWARK_DT_READ_TOKEN" {
		t.Errorf("missing = %v", spec.Missing)
	}
	docs := strings.Split(spec.Secrets, "---\n")
	if len(docs) != 2 {
		t.Fatalf("two Secrets expected:\n%s", spec.Secrets)
	}
	if !strings.Contains(docs[0], "name: "+SecurityName) || !strings.Contains(docs[0], "key-value-1") {
		t.Errorf("security secret:\n%s", docs[0])
	}
	if !strings.Contains(docs[1], "name: "+AgentSecretsName) || !strings.Contains(docs[1], "ANTHROPIC_API_KEY: sk-ant-secret") {
		t.Errorf("agent secret:\n%s", docs[1])
	}
	if strings.Contains(spec.Secrets, "pg-secret") || strings.Contains(docs[1], "FLOWARK_DT_READ_TOKEN") {
		t.Errorf("only stored keys of the agent belong in its Secret:\n%s", spec.Secrets)
	}
	if strings.Contains(spec.Values, "sk-ant-secret") || strings.Contains(spec.Values, "key-value-1") {
		t.Error("a secret value must never be in the values file")
	}
}

func TestShouldCreateNoAgentSecretWhenThereIsNoKey(t *testing.T) {
	spec, _ := BuildSpec(Inputs{State: baseState(t), Catalog: cat(t), Resolve: resolver(securityOnly)})
	if strings.Count(spec.Secrets, "kind: Secret") != 1 || strings.Contains(spec.Secrets, AgentSecretsName) {
		t.Errorf("secrets:\n%s", spec.Secrets)
	}
}

func TestShouldRefuseToInstallWithoutTheSecurityKey(t *testing.T) {
	_, err := BuildSpec(Inputs{State: baseState(t), Catalog: cat(t), Resolve: resolver(nil)})
	if err == nil || !strings.Contains(err.Error(), "security key is not stored") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldKeepOnlyTheDownloadSitesForASourceBuild(t *testing.T) {
	s := baseState(t)
	s.Set("version.source", "source")
	s.Set("mirrors.FLOWARK_MAVEN_REPO_URL", "https://art.example.com/maven")
	s.Set("mirrors.FLOWARK_PYTHON_IMAGE", "art.example.com/python:3.12-slim")
	s.Set("security.seed", true)
	spec, _ := BuildSpec(Inputs{State: s, Catalog: cat(t), Resolve: resolver(securityOnly)})
	got := spec.Build.Values
	if got["FLOWARK_MAVEN_REPO_URL"] != "https://art.example.com/maven" || got["FLOWARK_PYTHON_IMAGE"] != "art.example.com/python:3.12-slim" {
		t.Errorf("build = %v", got)
	}
	for k := range got {
		if strings.Contains(k, "SECRET") || strings.Contains(k, "SEED") || strings.Contains(k, "PUBLIC") {
			t.Errorf("%s does not belong in a build", k)
		}
	}
}

// ---- the project ----------------------------------------------------------------------------------------------------------------

type fakeRunner struct {
	runs    []string
	dirs    []string
	started [][]string
	killed  []int
	outputs map[string]string
	errs    map[string]error
	failRun string
}

func (f *fakeRunner) Run(dir string, argv ...string) error {
	cmd := strings.Join(argv, " ")
	f.runs = append(f.runs, cmd)
	f.dirs = append(f.dirs, dir)
	if f.failRun != "" && strings.Contains(cmd, f.failRun) {
		return errors.New("exit status 1")
	}
	return nil
}

func (f *fakeRunner) Output(dir string, argv ...string) (string, error) {
	cmd := strings.Join(argv, " ")
	f.runs = append(f.runs, cmd)
	for prefix, out := range f.outputs {
		if strings.HasPrefix(cmd, prefix) {
			return out, f.errs[prefix]
		}
	}
	return "", nil
}

func (f *fakeRunner) Start(argv ...string) (int, error) {
	f.started = append(f.started, argv)
	return 4242, nil
}

func (f *fakeRunner) Kill(pid int) error { f.killed = append(f.killed, pid); return nil }

func newProject(t *testing.T) (*Project, *fakeRunner) {
	t.Helper()
	f := &fakeRunner{outputs: map[string]string{}, errs: map[string]error{}}
	p := NewProject(filepath.Join(t.TempDir(), "minikube"))
	p.Runner = f
	p.Sleep = func(time.Duration) {}
	p.Probe = func(string) error { return nil }
	return p, f
}

func prepared(t *testing.T, fromSource bool) (*Project, *fakeRunner) {
	t.Helper()
	p, f := newProject(t)
	p.Source = filepath.Join(t.TempDir(), "src")
	s := baseState(t)
	if fromSource {
		s.Set("version.source", "source")
		s.Set("mirrors.FLOWARK_NPM_REGISTRY", "https://art.example.com/npm")
	}
	spec, err := BuildSpec(Inputs{State: s, Catalog: cat(t), Resolve: resolver(securityOnly)})
	if err != nil {
		t.Fatal(err)
	}
	if err := p.Prepare(spec, fromSource); err != nil {
		t.Fatal(err)
	}
	return p, f
}

func TestShouldWriteTheChartTheValuesAndThePrivateSecrets(t *testing.T) {
	p, _ := prepared(t, false)
	for _, f := range []string{"chart/Chart.yaml", "chart/values.yaml", "chart/values-minikube.yaml", "chart/templates/_helpers.tpl", "chart/.helmignore", "values-flowark.yaml", "secrets.yaml"} {
		if _, err := os.Stat(filepath.Join(p.Dir, filepath.FromSlash(f))); err != nil {
			t.Errorf("%s: %v", f, err)
		}
	}
	if _, err := os.Stat(filepath.Join(p.Dir, "build.env")); err == nil {
		t.Error("a release install builds nothing")
	}
	if runtime.GOOS != "windows" {
		info, _ := os.Stat(filepath.Join(p.Dir, "secrets.yaml"))
		if info.Mode().Perm() != 0o600 {
			t.Errorf("secrets.yaml mode = %v", info.Mode().Perm())
		}
	}
}

func TestShouldWriteTheBuildSettingsOnlyForASourceBuild(t *testing.T) {
	p, _ := prepared(t, true)
	data, err := os.ReadFile(filepath.Join(p.Dir, "build.env"))
	if err != nil || !strings.Contains(string(data), "FLOWARK_NPM_REGISTRY=https://art.example.com/npm") {
		t.Fatalf("build.env: %v\n%s", err, data)
	}
}

func TestShouldInstallTheReleaseInTheRightOrderAndOpenThePortForward(t *testing.T) {
	p, f := prepared(t, false)
	if err := p.Up(); err != nil {
		t.Fatal(err)
	}
	joined := strings.Join(f.runs, "\n")
	order := []string{"kubectl --context minikube create namespace flowark", "kubectl --context minikube apply -f", "helm --kube-context minikube upgrade --install flowark"}
	last := -1
	for _, want := range order {
		at := strings.Index(joined, want)
		if at < 0 || at < last {
			t.Fatalf("%q is missing or out of order in:\n%s", want, joined)
		}
		last = at
	}
	for _, want := range []string{"values-minikube.yaml", "values-flowark.yaml", "--namespace flowark", "--wait"} {
		if !strings.Contains(joined, want) {
			t.Errorf("helm is missing %q:\n%s", want, joined)
		}
	}
	if len(f.started) != 1 || strings.Join(f.started[0], " ") != "kubectl --context minikube --namespace flowark port-forward svc/flowark-web 5173:8080" {
		t.Errorf("port-forward = %v", f.started)
	}
	if data, _ := os.ReadFile(filepath.Join(p.Dir, "forward.pid")); strings.TrimSpace(string(data)) != "4242 5173" {
		t.Errorf("forward.pid = %q", data)
	}
	if strings.Contains(joined, "docker compose") || strings.Contains(joined, "image load") {
		t.Error("a release install builds and loads nothing")
	}
}

func TestShouldBuildAndLoadTheImagesBeforeInstallingFromSource(t *testing.T) {
	p, f := prepared(t, true)
	if err := p.Up(); err != nil {
		t.Fatal(err)
	}
	joined := strings.Join(f.runs, "\n")
	build := strings.Index(joined, "docker compose --project-name flowark-build")
	load := strings.Index(joined, "minikube image load flowark-api:local flowark-web:local flowark-agent:local")
	install := strings.Index(joined, "helm --kube-context")
	if build < 0 || load < build || install < load {
		t.Fatalf("build, load, install expected:\n%s", joined)
	}
	if f.dirs[0] != p.Source || !strings.Contains(joined, filepath.Join(p.Source, "docker-compose.yml")) || !strings.Contains(joined, "--env-file "+filepath.Join(p.Dir, "build.env")) {
		t.Errorf("the build runs in the source folder with the company's sites: %v\n%s", f.dirs, joined)
	}
}

func TestShouldAcceptANamespaceThatAlreadyExists(t *testing.T) {
	p, f := prepared(t, false)
	f.outputs["kubectl --context minikube create namespace"] = `Error from server (AlreadyExists): namespaces "flowark" already exists`
	f.errs["kubectl --context minikube create namespace"] = errors.New("exit status 1")
	if err := p.Up(); err != nil {
		t.Fatalf("a second install reuses the namespace: %v", err)
	}
}

func TestShouldExplainAFailedBuildAndAFailedInstall(t *testing.T) {
	p, f := prepared(t, true)
	f.failRun = "docker compose"
	if err := p.Up(); err == nil || !strings.Contains(err.Error(), "could not build the images from source") {
		t.Fatalf("err = %v", err)
	}
	p2, f2 := prepared(t, false)
	f2.failRun = "helm"
	err := p2.Up()
	if err == nil || !strings.Contains(err.Error(), "flowcli logs") {
		t.Fatalf("err = %v", err)
	}
	if len(f2.started) != 0 {
		t.Error("no port-forward when the install failed")
	}
}

func TestShouldNeedTheSourceFolderForASourceBuild(t *testing.T) {
	p, _ := newProject(t)
	spec, _ := BuildSpec(Inputs{State: baseState(t), Catalog: cat(t), Resolve: resolver(securityOnly)})
	if err := p.Prepare(spec, true); err == nil || !strings.Contains(err.Error(), "source code") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldReplaceAnEarlierPortForwardWhenStartingAgain(t *testing.T) {
	p, f := prepared(t, false)
	_ = os.WriteFile(filepath.Join(p.Dir, "forward.pid"), []byte("777 5173\n"), 0o600)
	if err := p.Up(); err != nil {
		t.Fatal(err)
	}
	if len(f.killed) != 1 || f.killed[0] != 777 {
		t.Errorf("the old forward must end: %v", f.killed)
	}
}

func TestShouldStopByClosingTheForwardAndRemovingTheRelease(t *testing.T) {
	p, f := prepared(t, false)
	_ = os.WriteFile(filepath.Join(p.Dir, "forward.pid"), []byte("4242 5173\n"), 0o600)
	if err := p.Stop(); err != nil {
		t.Fatal(err)
	}
	if len(f.killed) != 1 || f.killed[0] != 4242 {
		t.Errorf("killed = %v", f.killed)
	}
	if _, err := os.Stat(filepath.Join(p.Dir, "forward.pid")); err == nil {
		t.Error("the pid file goes with the forward")
	}
	if !strings.Contains(strings.Join(f.runs, "\n"), "helm --kube-context minikube uninstall flowark --namespace flowark") {
		t.Errorf("runs = %v", f.runs)
	}
	for _, r := range f.runs {
		if strings.Contains(r, "delete pvc") || strings.Contains(r, "delete secret") {
			t.Errorf("stopping keeps the data: %s", r)
		}
	}
}

func TestShouldNotMindStoppingSomethingThatIsAlreadyGone(t *testing.T) {
	p, f := prepared(t, false)
	f.outputs["helm --kube-context minikube uninstall"] = "Error: uninstall: Release not loaded: flowark: release: not found"
	f.errs["helm --kube-context minikube uninstall"] = errors.New("exit status 1")
	if err := p.Stop(); err != nil {
		t.Fatalf("already stopped is fine: %v", err)
	}
}

func TestShouldReadThePortBackFromTheForwardFile(t *testing.T) {
	p, _ := newProject(t)
	_ = os.MkdirAll(p.Dir, 0o700)
	_ = os.WriteFile(filepath.Join(p.Dir, "forward.pid"), []byte("12 5180\n"), 0o600)
	p.Use(false)
	if p.WebURL() != "http://localhost:5180" {
		t.Errorf("url = %s", p.WebURL())
	}
}

func TestShouldShowThePodsAndWhetherThePortForwardAnswers(t *testing.T) {
	p, f := newProject(t)
	f.outputs["kubectl --context minikube --namespace flowark get pods"] = "NAME  READY  STATUS\nflowark-api  1/1  Running\n"
	out, err := p.Status()
	if err != nil || !strings.Contains(out, "flowark-api  1/1  Running") || !strings.Contains(out, "Port-forward: http://localhost:5173") {
		t.Fatalf("%q %v", out, err)
	}
	p.Probe = func(string) error { return errors.New("refused") }
	out, _ = p.Status()
	if !strings.Contains(out, "Port-forward: not running") {
		t.Errorf("%q", out)
	}
}

func TestShouldShowTheLogsOfOneServiceOrAllThree(t *testing.T) {
	p, f := newProject(t)
	if err := p.Logs("api"); err != nil {
		t.Fatal(err)
	}
	if err := p.Logs("flowark-agent"); err != nil {
		t.Fatal(err)
	}
	if err := p.Logs(""); err != nil {
		t.Fatal(err)
	}
	want := []string{"kubectl --context minikube --namespace flowark logs deployment/flowark-api --tail 200", "kubectl --context minikube --namespace flowark logs deployment/flowark-agent --tail 200"}
	for i, w := range want {
		if f.runs[i] != w {
			t.Errorf("command %d = %s, want %s", i, f.runs[i], w)
		}
	}
	if len(f.runs) != 5 {
		t.Errorf("one, one and all three: %v", f.runs)
	}
}

func TestShouldFindTheReleaseAndTheVolumeOfAnEarlierInstallation(t *testing.T) {
	p, f := newProject(t)
	f.outputs["helm --kube-context minikube list"] = "flowark\nother\n"
	f.outputs["kubectl --context minikube --namespace flowark get pvc"] = "persistentvolumeclaim/flowark-api-data\n"
	e, _ := p.Existing()
	if len(e.Containers) != 1 || !strings.Contains(e.Volume, "flowark-api-data") || !e.Any() {
		t.Fatalf("existing = %+v", e)
	}
}

func TestShouldFindNothingWhenThereIsNoCluster(t *testing.T) {
	p, f := newProject(t)
	f.outputs["helm"] = "Error: Kubernetes cluster unreachable"
	f.errs["helm"] = errors.New("exit status 1")
	e, err := p.Existing()
	if err != nil || e.Any() {
		t.Fatalf("%+v %v", e, err)
	}
}

func TestShouldRemoveTheDataOnlyWhenAsked(t *testing.T) {
	p, f := newProject(t)
	if err := p.Remove(true); err != nil {
		t.Fatal(err)
	}
	joined := strings.Join(f.runs, "\n")
	if !strings.Contains(joined, "helm --kube-context minikube uninstall flowark") || !strings.Contains(joined, "delete secret flowark-agent-secrets") {
		t.Errorf("runs:\n%s", joined)
	}
	if strings.Contains(joined, "delete pvc") || strings.Contains(joined, "delete secret flowark-security") {
		t.Errorf("the data stays:\n%s", joined)
	}

	p2, f2 := newProject(t)
	if err := p2.Remove(false); err != nil {
		t.Fatal(err)
	}
	joined = strings.Join(f2.runs, "\n")
	if !strings.Contains(joined, "delete pvc flowark-api-data") || !strings.Contains(joined, "delete secret flowark-security") {
		t.Errorf("the data goes:\n%s", joined)
	}
}

func TestShouldWaitUntilTheWebAppAndTheApiAnswer(t *testing.T) {
	p, _ := newProject(t)
	calls, sleeps := 0, 0
	p.Probe = func(string) error {
		calls++
		if calls < 5 {
			return errors.New("refused")
		}
		return nil
	}
	p.Sleep = func(time.Duration) { sleeps++ }
	if err := p.WaitHealthy(); err != nil || sleeps == 0 {
		t.Fatalf("err=%v sleeps=%d", err, sleeps)
	}
	p.Timeout = 0
	p.Probe = func(string) error { return errors.New("refused") }
	if err := p.WaitHealthy(); err == nil || !strings.Contains(err.Error(), "flowcli logs") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldStartMinikubeOnlyWhenItIsNotRunning(t *testing.T) {
	p, f := newProject(t)
	f.outputs["minikube status"] = "Running\n"
	if !p.ClusterRunning() {
		t.Error("a running cluster is used as it is")
	}
	f.outputs["minikube status"] = "Stopped\n"
	f.errs["minikube status"] = errors.New("exit status 7")
	if p.ClusterRunning() {
		t.Error("a stopped cluster is not running")
	}
	if err := p.StartCluster(); err != nil || f.runs[len(f.runs)-1] != "minikube start --cpus 4 --memory 6g" {
		t.Errorf("err=%v last=%v", err, f.runs[len(f.runs)-1])
	}
}

// ---- checks against the real repository and the real helm -------------------------------------------------------------------------

func TestShouldKeepTheEmbeddedChartTheSameAsTheRepositorys(t *testing.T) {
	_, here, _, _ := runtime.Caller(0)
	repo := filepath.Join(filepath.Dir(here), "..", "..", "..", "..", "..", "deploy", "helm", "flowark")
	if _, err := os.Stat(repo); err != nil {
		t.Skip("not running inside the Flowark repository")
	}
	norm := func(b []byte) string { return strings.ReplaceAll(string(b), "\r\n", "\n") }
	count := 0
	err := fs.WalkDir(Chart, "chart", func(path string, d fs.DirEntry, err error) error {
		if err != nil || d.IsDir() {
			return err
		}
		count++
		embedded, _ := Chart.ReadFile(path)
		original, err := os.ReadFile(filepath.Join(repo, filepath.FromSlash(strings.TrimPrefix(path, "chart/"))))
		if err != nil {
			t.Errorf("%s is in the embedded chart but not in deploy/helm/flowark", path)
			return nil
		}
		if norm(embedded) != norm(original) {
			t.Errorf("%s differs: copy deploy/helm/flowark to apps/flowcli/internal/targets/kube/chart", path)
		}
		return nil
	})
	if err != nil || count < 15 {
		t.Fatalf("err=%v files=%d", err, count)
	}
}

// helm template only renders the chart: it contacts no cluster.
func TestShouldProduceValuesThatTheChartRenders(t *testing.T) {
	if out, err := exec.Command("helm", "version", "--short").CombinedOutput(); err != nil {
		t.Skip("helm is not available: " + string(out))
	}
	s := baseState(t)
	s.Set("ai.enabled", true)
	s.Set("ai.llm", "anthropic")
	s.Set("ai.loglevel", "metadata")
	s.Set("ai.FLOWARK_DT_URL", "https://abc12345.apps.dynatrace.com")
	s.Set("security.seed", true)
	for _, fromSource := range []bool{false, true} {
		if fromSource {
			s.Set("version.source", "source")
		}
		p, _ := newProject(t)
		p.Source = t.TempDir()
		spec, err := BuildSpec(Inputs{State: s, Catalog: cat(t), Resolve: resolver(securityOnly)})
		if err != nil {
			t.Fatal(err)
		}
		if err := p.Prepare(spec, fromSource); err != nil {
			t.Fatal(err)
		}
		cmd := exec.Command("helm", "template", Release, p.chartDir(), "--namespace", Namespace,
			"-f", filepath.Join(p.chartDir(), "values-minikube.yaml"), "-f", p.valuesFile())
		if out, err := cmd.CombinedOutput(); err != nil {
			t.Fatalf("helm rejected the values (source=%v): %v\n%s", fromSource, err, out)
		}
	}
}
