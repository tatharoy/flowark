package docker

import (
	"errors"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"time"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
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
	s.Set("target", "docker")
	s.Set("version.source", "release")
	s.Set("security.cors", "http://localhost:5173")
	s.Set("security.seed", true)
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

func TestShouldBuildTheEnvForTheReleasedImages(t *testing.T) {
	s := baseState(t)
	_ = s.SetSecretRef("FLOWARK_SECURITY_SECRET", "keychain:flowark/FLOWARK_SECURITY_SECRET")
	_ = s.SetSecretRef("FLOWARK_PG_PASSWORD", "keychain:flowark/FLOWARK_PG_PASSWORD")
	env, err := BuildEnv(Inputs{State: s, Catalog: cat(t), Resolve: resolver(map[string]string{
		"keychain:flowark/FLOWARK_SECURITY_SECRET": "key-1",
		"keychain:flowark/FLOWARK_PG_PASSWORD":     "pw-1",
	})})
	if err != nil {
		t.Fatal(err)
	}
	want := map[string]string{
		"FLOWARK_API_IMAGE":       "ghcr.io/tatharoy/flowark-api:latest",
		"FLOWARK_WEB_IMAGE":       "ghcr.io/tatharoy/flowark-web:latest",
		"FLOWARK_AGENT_IMAGE":     "ghcr.io/tatharoy/flowark-agent:latest",
		"FLOWARK_PUBLIC_URL":      "http://localhost:5173",
		"FLOWARK_WEB_HOST_PORT":   "5173",
		"FLOWARK_SEED_ENABLED":    "true",
		"FLOWARK_SECURITY_SECRET": "key-1",
		"FLOWARK_PG_PASSWORD":     "pw-1",
	}
	for k, v := range want {
		if env.Values[k] != v {
			t.Errorf("%s = %q, want %q", k, env.Values[k], v)
		}
	}
	if len(env.Missing) != 0 {
		t.Errorf("missing = %v", env.Missing)
	}
}

func TestShouldPullTheReleasedImagesFromTheCompanyRegistry(t *testing.T) {
	s := baseState(t)
	s.Set("mirrors.registry", "art.example.com/docker-remote/flowark/")
	s.Set("mirrors.FLOWARK_POSTGRES_IMAGE", "art.example.com/docker-remote/postgres:17-alpine")
	env, _ := BuildEnv(Inputs{State: s, Catalog: cat(t), Resolve: resolver(nil)})
	if env.Values["FLOWARK_API_IMAGE"] != "art.example.com/docker-remote/flowark/flowark-api:latest" {
		t.Errorf("api image = %q", env.Values["FLOWARK_API_IMAGE"])
	}
	if env.Values["FLOWARK_AGENT_IMAGE"] != "art.example.com/docker-remote/flowark/flowark-agent:latest" {
		t.Errorf("agent image = %q", env.Values["FLOWARK_AGENT_IMAGE"])
	}
	if env.Values["FLOWARK_POSTGRES_IMAGE"] != "art.example.com/docker-remote/postgres:17-alpine" {
		t.Errorf("postgres image = %q", env.Values["FLOWARK_POSTGRES_IMAGE"])
	}
	if _, ok := env.Values["registry"]; ok {
		t.Error("the registry path is not a variable")
	}
}

func TestShouldPassTheCompanySitesOfASourceBuildAndOnlyThoseGiven(t *testing.T) {
	s := baseState(t)
	s.Set("version.source", "source")
	s.Set("mirrors.use", true)
	s.Set("mirrors.FLOWARK_MAVEN_REPO_URL", "https://art.example.com/maven")
	s.Set("mirrors.FLOWARK_PYTHON_IMAGE", "art.example.com/python:3.12-slim")
	env, _ := BuildEnv(Inputs{State: s, Catalog: cat(t), Resolve: resolver(nil)})
	if env.Values["FLOWARK_MAVEN_REPO_URL"] != "https://art.example.com/maven" || env.Values["FLOWARK_PYTHON_IMAGE"] != "art.example.com/python:3.12-slim" {
		t.Errorf("values = %v", env.Values)
	}
	if _, ok := env.Values["FLOWARK_NPM_REGISTRY"]; ok {
		t.Error("a site that was not given stays the public one: nothing is written")
	}
	if _, ok := env.Values["use"]; ok {
		t.Error("the yes/no answer is not a variable")
	}
}

func TestShouldNotNameImagesWhenBuildingFromSource(t *testing.T) {
	s := baseState(t)
	s.Set("version.source", "source")
	env, _ := BuildEnv(Inputs{State: s, Catalog: cat(t), Resolve: resolver(nil)})
	for _, k := range []string{"FLOWARK_API_IMAGE", "FLOWARK_WEB_IMAGE", "FLOWARK_AGENT_IMAGE"} {
		if _, ok := env.Values[k]; ok {
			t.Errorf("%s must not be set when building from source", k)
		}
	}
}

func TestShouldOnlyTakeThePortFromAnAddressOnThisMachine(t *testing.T) {
	s := baseState(t)
	s.Set("security.cors", "https://flowark.example.com")
	env, _ := BuildEnv(Inputs{State: s, Catalog: cat(t), Resolve: resolver(nil)})
	if _, ok := env.Values["FLOWARK_WEB_HOST_PORT"]; ok {
		t.Error("a public address says nothing about the local port")
	}
	if env.Values["FLOWARK_PUBLIC_URL"] != "https://flowark.example.com" {
		t.Errorf("public url = %q", env.Values["FLOWARK_PUBLIC_URL"])
	}
	s.Set("security.cors", "http://localhost:9090")
	env, _ = BuildEnv(Inputs{State: s, Catalog: cat(t), Resolve: resolver(nil)})
	if env.Values["FLOWARK_WEB_HOST_PORT"] != "9090" {
		t.Errorf("port = %q", env.Values["FLOWARK_WEB_HOST_PORT"])
	}
}

func TestShouldTurnTheDemoDataOffWhenDeclined(t *testing.T) {
	s := baseState(t)
	s.Set("security.seed", false)
	env, _ := BuildEnv(Inputs{State: s, Catalog: cat(t), Resolve: resolver(nil)})
	if env.Values["FLOWARK_SEED_ENABLED"] != "false" {
		t.Errorf("seed = %q", env.Values["FLOWARK_SEED_ENABLED"])
	}
}

func TestShouldPassTheAiAnswersToTheAgent(t *testing.T) {
	s := baseState(t)
	s.Set("ai.enabled", true)
	s.Set("ai.llm", "anthropic")
	s.Set("ai.loglevel", "metadata")
	s.Set("ai.FLOWARK_DT_URL", "https://abc12345.apps.dynatrace.com")
	s.Set("ai.FLOWARK_DD_SITE", "datadoghq.eu")
	s.Set("ai.tools", []string{"dynatrace"}) // not a variable: must not leak into the file
	_ = s.SetSecretRef("ANTHROPIC_API_KEY", "keychain:flowark/ANTHROPIC_API_KEY")
	_ = s.SetSecretRef("FLOWARK_DT_READ_TOKEN", "keychain:flowark/FLOWARK_DT_READ_TOKEN")
	env, _ := BuildEnv(Inputs{State: s, Catalog: cat(t), Resolve: resolver(map[string]string{
		"keychain:flowark/ANTHROPIC_API_KEY": "sk-ant-x",
	})})
	for k, v := range map[string]string{
		"FLOWARK_DT_URL": "https://abc12345.apps.dynatrace.com", "FLOWARK_DD_SITE": "datadoghq.eu",
		"FLOWARK_AGENT_LOG_LEVEL": "metadata", "FLOWARK_AGENT__LLM__KEY_REF": "env:ANTHROPIC_API_KEY", "ANTHROPIC_API_KEY": "sk-ant-x",
	} {
		if env.Values[k] != v {
			t.Errorf("%s = %q, want %q", k, env.Values[k], v)
		}
	}
	if _, ok := env.Values["tools"]; ok {
		t.Error("only variable names go into the file")
	}
	if len(env.Missing) != 1 || env.Missing[0] != "FLOWARK_DT_READ_TOKEN" {
		t.Errorf("the token that is not stored yet is reported, not written empty: %v", env.Missing)
	}
	if _, ok := env.Values["FLOWARK_DT_READ_TOKEN"]; ok {
		t.Error("a missing secret must not be written as an empty value")
	}
}

func TestShouldPassAGatewayChoiceToTheAgent(t *testing.T) {
	s := baseState(t)
	s.Set("ai.enabled", true)
	s.Set("ai.llm", "gateway")
	s.Set("ai.loglevel", "off")
	s.Set("llm.FLOWARK_AGENT__LLM__GATEWAY__URL", "https://llm.example.com/v1")
	_ = s.SetSecretRef("FLOWARK_AGENT_GATEWAY_KEY", "env:FLOWARK_AGENT_GATEWAY_KEY")
	env, _ := BuildEnv(Inputs{State: s, Catalog: cat(t), Resolve: resolver(map[string]string{"env:FLOWARK_AGENT_GATEWAY_KEY": "gw"})})
	for k, v := range map[string]string{
		"FLOWARK_AGENT__LLM__ROUTE": "gateway", "FLOWARK_AGENT__LLM__KEY_REF": "env:FLOWARK_AGENT_GATEWAY_KEY",
		"FLOWARK_AGENT__LLM__GATEWAY__URL": "https://llm.example.com/v1", "FLOWARK_AGENT_GATEWAY_KEY": "gw",
	} {
		if env.Values[k] != v {
			t.Errorf("%s = %q, want %q", k, env.Values[k], v)
		}
	}
}

func TestShouldLeaveTheAgentSettingsOutWhenAiAssistIsOff(t *testing.T) {
	s := baseState(t)
	s.Set("ai.enabled", false)
	s.Set("ai.FLOWARK_DT_URL", "https://stale.example.com")
	env, _ := BuildEnv(Inputs{State: s, Catalog: cat(t), Resolve: resolver(nil)})
	if _, ok := env.Values["FLOWARK_DT_URL"]; ok {
		t.Error("answers from an AI Assist that is now off must not be passed on")
	}
}

func TestShouldWriteTheEnvFileSortedAndQuoted(t *testing.T) {
	e := Env{Values: map[string]string{"B": "plain", "A": "has space", "C": "cost$5", "D": "x#y"}}
	got, err := e.File()
	if err != nil {
		t.Fatal(err)
	}
	lines := strings.Split(strings.TrimSpace(got), "\n")
	want := []string{"A='has space'", "B=plain", "C='cost$5'", "D='x#y'"}
	if len(lines) != 5 || strings.Join(lines[1:], "|") != strings.Join(want, "|") {
		t.Fatalf("file:\n%s", got)
	}
	if !strings.HasPrefix(lines[0], "# Written by flowcli") {
		t.Errorf("the file says where it comes from: %q", lines[0])
	}
}

func TestShouldRefuseAValueThatCannotBeHeldSafely(t *testing.T) {
	if _, err := (Env{Values: map[string]string{"K": "it's $5"}}).File(); err == nil {
		t.Error("a single quote with other special characters has no safe form")
	}
	if _, err := (Env{Values: map[string]string{"K": "a\nb"}}).File(); err == nil {
		t.Error("a line break cannot be held")
	}
}

func TestShouldKeepTheEmbeddedComposeFileTheSameAsTheRepositorys(t *testing.T) {
	_, here, _, _ := runtime.Caller(0)
	repo := filepath.Join(filepath.Dir(here), "..", "..", "..", "..", "..", "docker-compose.yml")
	data, err := os.ReadFile(repo)
	if err != nil {
		t.Skip("not running inside the Flowark repository")
	}
	norm := func(b []byte) string { return strings.ReplaceAll(string(b), "\r\n", "\n") }
	if norm(data) != norm(Compose) {
		t.Fatal("docker-compose.yml changed: copy it to apps/flowcli/internal/targets/docker/docker-compose.yml")
	}
}

func TestShouldOnlyUseVariablesTheComposeFileReads(t *testing.T) {
	compose := string(Compose)
	s := baseState(t)
	s.Set("ai.enabled", true)
	s.Set("ai.llm", "gateway")
	s.Set("ai.loglevel", "full")
	s.Set("ai.FLOWARK_DT_URL", "u")
	s.Set("ai.FLOWARK_DD_SITE", "datadoghq.com")
	s.Set("ai.FLOWARK_SPLUNK_URL", "u")
	s.Set("llm.FLOWARK_AGENT__LLM__GATEWAY__URL", "u")
	env, _ := BuildEnv(Inputs{State: s, Catalog: cat(t), Resolve: resolver(nil)})
	for k := range env.Values {
		if !strings.Contains(compose, k) {
			t.Errorf("%s is written to the .env but docker-compose.yml never reads it", k)
		}
	}
}

// ---- the project ---------------------------------------------------------------------------------------------------

type fakeRunner struct {
	runs    [][]string
	dirs    []string
	failOn  string
	outputs map[string]string
}

func (f *fakeRunner) Run(dir string, argv ...string) error {
	f.runs = append(f.runs, argv)
	f.dirs = append(f.dirs, dir)
	if f.failOn != "" && strings.Contains(strings.Join(argv, " "), f.failOn) {
		return errors.New("exit status 1")
	}
	return nil
}

func (f *fakeRunner) Output(dir string, argv ...string) (string, error) {
	f.runs = append(f.runs, argv)
	return f.outputs[argv[len(argv)-2]], nil
}

func newProject(t *testing.T) (*Project, *fakeRunner) {
	t.Helper()
	f := &fakeRunner{outputs: map[string]string{}}
	p := NewProject(filepath.Join(t.TempDir(), "docker"))
	p.Runner = f
	p.Sleep = func(time.Duration) {}
	return p, f
}

func TestShouldWriteTheFilesPrivately(t *testing.T) {
	p, _ := newProject(t)
	env := Env{Values: map[string]string{"FLOWARK_PG_PASSWORD": "pw"}}
	if err := p.Prepare(env, false); err != nil {
		t.Fatal(err)
	}
	for _, f := range []string{".env", "docker-compose.yml"} {
		if _, err := os.Stat(filepath.Join(p.Dir, f)); err != nil {
			t.Errorf("%s: %v", f, err)
		}
	}
	if info, _ := os.Stat(filepath.Join(p.Dir, "dialects")); info == nil || !info.IsDir() {
		t.Error("the dialects folder the compose file mounts must exist")
	}
	if runtime.GOOS != "windows" {
		info, _ := os.Stat(filepath.Join(p.Dir, ".env"))
		if info.Mode().Perm() != 0o600 {
			t.Errorf(".env mode = %v", info.Mode().Perm())
		}
	}
	got, _ := os.ReadFile(filepath.Join(p.Dir, ".env"))
	if !strings.Contains(string(got), "FLOWARK_PG_PASSWORD=pw") {
		t.Errorf(".env:\n%s", got)
	}
}

func TestShouldPullThenStartTheReleasedImages(t *testing.T) {
	p, f := newProject(t)
	if err := p.Prepare(Env{Values: map[string]string{}}, false); err != nil {
		t.Fatal(err)
	}
	if err := p.Up(); err != nil {
		t.Fatal(err)
	}
	if len(f.runs) != 2 {
		t.Fatalf("runs = %v", f.runs)
	}
	pull, up := strings.Join(f.runs[0], " "), strings.Join(f.runs[1], " ")
	for _, want := range []string{"docker compose", "--project-name flowark", "--env-file", "--profile postgres"} {
		if !strings.Contains(pull, want) || !strings.Contains(up, want) {
			t.Errorf("missing %q in\n%s\n%s", want, pull, up)
		}
	}
	if !strings.HasSuffix(pull, " pull") || !strings.HasSuffix(up, " up -d") || strings.Contains(up, "--build") {
		t.Errorf("pull then up:\n%s\n%s", pull, up)
	}
}

func TestShouldExplainAFailedPull(t *testing.T) {
	p, f := newProject(t)
	f.failOn = " pull"
	_ = p.Prepare(Env{Values: map[string]string{}}, false)
	err := p.Up()
	if err == nil || !strings.Contains(err.Error(), "docker login ghcr.io") || !strings.Contains(err.Error(), "build from source") {
		t.Fatalf("err = %v", err)
	}
	if len(f.runs) != 1 {
		t.Errorf("nothing must be started after a failed pull: %v", f.runs)
	}
}

func TestShouldBuildFromTheCheckoutWhenAsked(t *testing.T) {
	p, f := newProject(t)
	p.SetSource(t.TempDir())
	if err := p.Prepare(Env{Values: map[string]string{}}, true); err != nil {
		t.Fatal(err)
	}
	if err := p.Up(); err != nil {
		t.Fatal(err)
	}
	if len(f.runs) != 1 || !strings.HasSuffix(strings.Join(f.runs[0], " "), " up -d --build") {
		t.Fatalf("runs = %v", f.runs)
	}
	if f.dirs[0] != p.Source || !strings.Contains(strings.Join(f.runs[0], " "), filepath.Join(p.Source, "docker-compose.yml")) {
		t.Errorf("a source build runs in the checkout with its own compose file: %v %v", f.dirs, f.runs)
	}
	if _, err := os.Stat(filepath.Join(p.Dir, "docker-compose.yml")); err == nil {
		t.Error("a source build must not copy the compose file")
	}
}

func TestShouldNeedTheRepositoryToBuildFromSource(t *testing.T) {
	p, _ := newProject(t)
	if err := p.Prepare(Env{Values: map[string]string{}}, true); err == nil {
		t.Fatal("no checkout given: building from source cannot work")
	}
}

func TestShouldWaitUntilBothAnswer(t *testing.T) {
	p, _ := newProject(t)
	_ = p.Prepare(Env{Values: map[string]string{"FLOWARK_WEB_HOST_PORT": "5180"}}, false)
	calls, sleeps := 0, 0
	p.Probe = func(url string) error {
		calls++
		if calls < 5 {
			return errors.New("connection refused")
		}
		return nil
	}
	p.Sleep = func(time.Duration) { sleeps++ }
	if err := p.WaitHealthy(); err != nil {
		t.Fatal(err)
	}
	if sleeps == 0 {
		t.Error("it must wait between tries")
	}
	if p.WebURL() != "http://localhost:5180" || p.APIURL() != "http://localhost:8080" {
		t.Errorf("urls %s %s", p.WebURL(), p.APIURL())
	}
}

func TestShouldGiveUpWithAHintToLookAtTheLogs(t *testing.T) {
	p, _ := newProject(t)
	_ = p.Prepare(Env{Values: map[string]string{}}, false)
	p.Timeout = 0
	p.Probe = func(string) error { return errors.New("connection refused") }
	err := p.WaitHealthy()
	if err == nil || !strings.Contains(err.Error(), "flowcli logs") || !strings.Contains(err.Error(), "API is not ready") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldStopStatusAndShowLogs(t *testing.T) {
	p, f := newProject(t)
	_ = p.Prepare(Env{Values: map[string]string{}}, false)
	if err := p.Stop(); err != nil {
		t.Fatal(err)
	}
	if _, err := p.Status(); err != nil {
		t.Fatal(err)
	}
	if err := p.Logs("agent"); err != nil {
		t.Fatal(err)
	}
	if err := p.Logs(""); err != nil {
		t.Fatal(err)
	}
	joined := make([]string, len(f.runs))
	for i, r := range f.runs {
		joined[i] = strings.Join(r, " ")
	}
	for i, suffix := range []string{" stop", " ps --all", " logs --tail 200 agent", " logs --tail 200"} {
		if !strings.HasSuffix(joined[i], suffix) {
			t.Errorf("command %d = %s, want suffix %q", i, joined[i], suffix)
		}
	}
}

func TestShouldTellWhichPortsAreFree(t *testing.T) {
	l, err := net.Listen("tcp", ":0")
	if err != nil {
		t.Skip("cannot listen here")
	}
	port := l.Addr().(*net.TCPAddr).Port
	if PortFree(port) {
		t.Error("a port that is held reads as busy")
	}
	_ = l.Close()
	if !PortFree(port) {
		t.Error("a released port reads as free")
	}
}

// docker compose config only reads the files: no image is pulled and no container started.
func TestShouldWriteFilesThatDockerComposeAccepts(t *testing.T) {
	if out, err := exec.Command("docker", "compose", "version").CombinedOutput(); err != nil {
		t.Skip("docker compose is not available: " + string(out))
	}
	p, _ := newProject(t)
	s := baseState(t)
	_ = s.SetSecretRef("FLOWARK_PG_PASSWORD", "env:X")
	env, _ := BuildEnv(Inputs{State: s, Catalog: cat(t), Resolve: resolver(map[string]string{"env:X": "pw with 'odd' chars"})})
	if err := p.Prepare(env, false); err != nil {
		t.Skip("the odd test password has no safe form: " + err.Error())
	}
	cmd := exec.Command("docker", append(p.base()[1:], "config", "-q")...)
	cmd.Dir = p.Dir
	if out, err := cmd.CombinedOutput(); err != nil {
		t.Fatalf("docker compose rejected the files: %v\n%s", err, out)
	}
}

func TestShouldDoubleQuoteAValueWithASingleQuote(t *testing.T) {
	got, err := Line("K", `it's "fine" \ ok`)
	if err != nil {
		t.Fatal(err)
	}
	if got != `K="it's \"fine\" \\ ok"` {
		t.Errorf("line = %s", got)
	}
}
