package setup

import (
	"errors"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prereq"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/zalando/go-keyring"
)

// fakeTools answers from a table and "installs" by flipping the entry to OK.
type fakeTools struct {
	status     map[string]prereq.Status
	canInstall map[string]bool
	installed  []string
}

func (f *fakeTools) Check(id string) prereq.Status {
	if s, ok := f.status[id]; ok {
		return s
	}
	return prereq.Status{Found: true, OK: true, Version: "1"}
}
func (f *fakeTools) InstallCommand(id string) ([]string, string, bool) {
	if f.canInstall[id] {
		return []string{"fake-install", id}, "", true
	}
	return nil, "Install " + id + " yourself.", false
}
func (f *fakeTools) Install(cmd []string) error {
	f.installed = append(f.installed, cmd[1])
	f.status[cmd[1]] = prereq.Status{Found: true, OK: true, Version: "1"}
	return nil
}
func (f *fakeTools) Available(string) string { return "" }
func (f *fakeTools) Name(id string) string   { return strings.ToUpper(id) }

type rig struct {
	t      *testing.T
	ctx    *steps.Context
	script *prompt.Scripted
	tools  *fakeTools
	dir    string
	env    map[string]string
}

func mustCatalog(t *testing.T) *catalog.Catalog {
	t.Helper()
	cat, err := catalog.Load()
	if err != nil {
		t.Fatal(err)
	}
	return cat
}

// asPrograms turns answers for Docker into answers for running as programs, which builds from source and installs nothing yet.
func asPrograms(a map[string]any) map[string]any {
	a["target"], a["database.kind"] = "processes", "h2"
	a["version"], a["version.sourcepath"], a["install.now"] = "source", "/work/flowark", false
	return a
}

func newRig(t *testing.T, answers map[string]any) *rig {
	t.Helper()
	keyring.MockInit()
	dir := t.TempDir()
	s, err := state.Load(filepath.Join(dir, "state.yaml"))
	if err != nil {
		t.Fatal(err)
	}
	script := &prompt.Scripted{Answers: answers}
	tools := &fakeTools{status: map[string]prereq.Status{}, canInstall: map[string]bool{}}
	envFile := filepath.Join(dir, ".env")
	r := &rig{t: t, script: script, tools: tools, dir: dir, env: map[string]string{}}
	r.ctx = &steps.Context{
		State: s, Prompter: script,
		Env: steps.Env{
			GOOS: "linux", Tools: tools, EnvFile: secrets.EnvFileStore{Path: envFile},
			Resolver:    &secrets.Resolver{EnvFile: envFile},
			Getenv:      func(k string) string { return r.env[k] },
			HasFile:     func(string) bool { return true },
			SourceGuess: func() string { return "/work/flowark" },
		},
	}
	return r
}

func (r *rig) run() error {
	cat, err := catalog.Load()
	if err != nil {
		r.t.Fatal(err)
	}
	return (&steps.Engine{Steps: Steps(cat)}).Run(r.ctx)
}

func (r *rig) said(sub string) bool {
	for _, s := range r.script.Said {
		if strings.Contains(s, sub) {
			return true
		}
	}
	return false
}

func (r *rig) asked(id string) bool {
	for _, a := range r.script.Asked {
		if a == id {
			return true
		}
	}
	return false
}

func dockerAnswers() map[string]any {
	return map[string]any{
		"target.where": "local", "target": "docker", "version": "release", "secrets.store": "envfile",
		"security.cors": "http://localhost:5173", "security.seed": true,
		"ai.enabled": false, "install.now": false, "mirrors.use": false,
	}
}

// pick answers the two "which tools" questions: logs, and monitoring, APM and traces together.
func pick(a map[string]any, logs, apm []string) {
	a["ai.tools.logs"] = logs
	a["ai.tools.apm"] = apm
}

func aiAnswers(extra map[string]any) map[string]any {
	a := dockerAnswers()
	a["ai.enabled"] = true
	a["ai.seed.keep"] = true
	pick(a, []string{"dynatrace"}, nil)
	a["ai.FLOWARK_DT_URL"] = "https://abc12345.apps.dynatrace.com"
	a["llm.provider"] = "anthropic"
	a["ai.loglevel"] = "metadata"
	for k, v := range extra {
		a[k] = v
	}
	return a
}

func TestShouldCollectTheAnswersForADockerSetupWithoutAi(t *testing.T) {
	r := newRig(t, dockerAnswers())
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	s := r.ctx.State
	if s.Str("target") != "docker" || s.Bool("ai.enabled") || !s.Bool("setup.complete") {
		t.Fatalf("answers = %v", s.Answers)
	}
	for _, name := range []string{"FLOWARK_SECURITY_SECRET", "FLOWARK_PG_PASSWORD"} {
		if _, ok := s.Secrets[name]; !ok {
			t.Errorf("%s must be generated and stored", name)
		}
	}
	if !r.said("Docker Compose") {
		t.Errorf("the compose database must be explained, said: %v", r.script.Said)
	}
	if !r.said("created by flowcli") || r.said("add it at the end") {
		t.Errorf("generated secrets are created by flowcli, nothing is missing: %v", r.script.Said)
	}
}

func TestShouldAskWhereFirstAndThenWhichWay(t *testing.T) {
	r := newRig(t, dockerAnswers())
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if len(r.script.Asked) < 2 || r.script.Asked[0] != "target.where" || r.script.Asked[1] != "target" {
		t.Fatalf("asked = %v", r.script.Asked)
	}
	var local, cloud []string
	for _, o := range r.script.Questions["target.where"].Options {
		switch o.Value {
		case "local":
			local = append(local, o.Label)
		case "cloud":
			cloud = append(cloud, o.Label)
		}
	}
	if len(local) != 1 || len(cloud) != 1 {
		t.Fatalf("the first question offers this machine or the cloud: %v", r.script.Questions["target.where"].Options)
	}
}

func TestShouldOfferTheLocalWaysAndTheCloudWays(t *testing.T) {
	r := newRig(t, dockerAnswers())
	_ = r.run()
	local := values(r.script.Questions["target"].Options)
	if strings.Join(local, ",") != "processes,docker,minikube" {
		t.Errorf("local ways = %v", local)
	}

	c := dockerAnswers()
	c["target.where"] = "cloud"
	c["target"] = "aks"
	r2 := newRig(t, c)
	err := r2.run()
	cloud := values(r2.script.Questions["target"].Options)
	if strings.Join(cloud, ",") != "server,aks,eks,gke,kubernetes,ecs" {
		t.Errorf("cloud ways = %v", cloud)
	}
	if err == nil || !strings.Contains(err.Error(), "not available") {
		t.Errorf("the cloud ways are not built yet and cannot be chosen: %v", err)
	}
}

func values(opts []prompt.Option) []string {
	var out []string
	for _, o := range opts {
		out = append(out, o.Value)
	}
	return out
}

func TestShouldNotOfferTargetsThatAreNotBuiltYet(t *testing.T) {
	a := dockerAnswers()
	a["target.where"] = "cloud"
	a["target"] = "gke"
	r := newRig(t, a)
	if err := r.run(); err == nil || !strings.Contains(err.Error(), "not available") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldSayWhereTheLatestReleaseIsDownloadedFrom(t *testing.T) {
	r2 := newRig(t, dockerAnswers())
	if err := r2.run(); err != nil {
		t.Fatal(err)
	}
	for _, img := range []string{"ghcr.io/tatharoy/flowark-api", "ghcr.io/tatharoy/flowark-web", "ghcr.io/tatharoy/flowark-agent"} {
		if !r2.said(img) {
			t.Errorf("the Docker release names its images, missing %s: %v", img, r2.script.Said)
		}
	}
}

func TestShouldNeverAskForASecretValue(t *testing.T) {
	r := newRig(t, aiAnswers(nil))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	for _, id := range []string{"ai.FLOWARK_DT_READ_TOKEN", "llm.ANTHROPIC_API_KEY", "database.password", "secret.FLOWARK_DT_READ_TOKEN"} {
		if r.asked(id) {
			t.Errorf("%s was asked for: flowcli tells the person how to add it instead", id)
		}
	}
	if got := r.ctx.State.Secrets["FLOWARK_DT_READ_TOKEN"]; got != "env:FLOWARK_DT_READ_TOKEN" {
		t.Errorf("ref = %q", got)
	}
	if !r.said("FLOWARK_DT_READ_TOKEN=<paste it here>") || !r.said(filepath.Join(r.dir, ".env")) {
		t.Errorf("the .env instructions name the line and the file: %v", r.script.Said)
	}
	if !r.said("add it at the end of the installation") {
		t.Error("the review must say which secrets are still to be added, and when")
	}
}

func TestShouldExplainHowToAddSecretsToTheKeychain(t *testing.T) {
	a := aiAnswers(map[string]any{"secrets.store": "keychain"})
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if !r.said("flowcli secret set FLOWARK_DT_READ_TOKEN") || !r.said("flowcli secret set ANTHROPIC_API_KEY") {
		t.Errorf("said: %v", r.script.Said)
	}
	if got := r.ctx.State.Secrets["ANTHROPIC_API_KEY"]; got != "keychain:flowark/ANTHROPIC_API_KEY" {
		t.Errorf("ref = %q", got)
	}
}

func TestShouldNeverPutAGeneratedSecretInTheStateFileOrSayIt(t *testing.T) {
	r := newRig(t, aiAnswers(nil))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	env, err := os.ReadFile(filepath.Join(r.dir, ".env"))
	if err != nil {
		t.Fatal(err)
	}
	var generated string
	for _, line := range strings.Split(string(env), "\n") {
		if v, ok := strings.CutPrefix(line, "FLOWARK_SECURITY_SECRET="); ok {
			generated = v
		}
	}
	if len(generated) < 32 {
		t.Fatalf("a generated key must be in the .env file: %q", env)
	}
	data, _ := os.ReadFile(r.ctx.State.Path())
	if strings.Contains(string(data), generated) {
		t.Error("the state file contains a generated secret")
	}
	for _, said := range r.script.Said {
		if strings.Contains(said, generated) {
			t.Fatalf("a secret was printed: %q", said)
		}
	}
}

func TestShouldLinkToTheProvidersOwnPagesForGettingAKey(t *testing.T) {
	r := newRig(t, aiAnswers(nil))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{"https://platform.claude.com/settings/keys", "https://platform.claude.com/docs/en/api/getting-started"} {
		if !r.said(want) {
			t.Errorf("missing %s; said:\n%s", want, strings.Join(r.script.Said, "\n"))
		}
	}
}

func TestShouldDescribeAiAssistAsAskingInNaturalLanguage(t *testing.T) {
	r := newRig(t, dockerAnswers())
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	help := r.script.Questions["ai.enabled"].Help
	if !strings.Contains(help, "natural language") || !strings.Contains(help, "What happened to order") {
		t.Errorf("help = %q", help)
	}
}

func TestShouldAskForDatabaseDetailsButNotThePassword(t *testing.T) {
	r := newRig(t, map[string]any{
		"target.where": "local", "target": "processes", "version": "source", "version.sourcepath": "/work/flowark", "install.now": false, "secrets.store": "keychain",
		"database.kind": "own", "database.type": "postgres",
		"database.host": "db.example.com", "database.port": "5432", "database.name": "flowark", "database.user": "flowark",
		"security.cors": "http://localhost:5173", "security.seed": false, "ai.enabled": false,
	})
	dialed := ""
	r.ctx.Env.Dial = func(addr string) error { dialed = addr; return nil }
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	s := r.ctx.State
	if s.Str("database.type") != "postgres" || s.Str("database.host") != "db.example.com" {
		t.Fatalf("answers = %v", s.Answers)
	}
	if dialed != "db.example.com:5432" {
		t.Errorf("the database must be reached before moving on, dialed %q", dialed)
	}
	if r.asked("database.password") {
		t.Error("the database password must not be asked for")
	}
	if s.Secrets["FLOWARK_PG_PASSWORD"] != "keychain:flowark/FLOWARK_PG_PASSWORD" || !r.said("flowcli secret set FLOWARK_PG_PASSWORD") {
		t.Errorf("the password is added by the person: %v %v", s.Secrets, r.script.Said)
	}
	if s.Bool("security.seed") {
		t.Error("demo data was declined")
	}
}

func TestShouldOfferH2WhenThereIsNoDatabase(t *testing.T) {
	r := newRig(t, map[string]any{
		"target.where": "local", "target": "processes", "version": "source", "version.sourcepath": "/work/flowark", "install.now": false, "secrets.store": "keychain",
		"database.kind": "h2", "security.cors": "http://localhost:5173", "security.seed": true, "ai.enabled": false,
	})
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.ctx.State.Str("database.type") != "h2" {
		t.Fatalf("answers = %v", r.ctx.State.Answers)
	}
	if _, ok := r.ctx.State.Secrets["FLOWARK_PG_PASSWORD"]; ok {
		t.Error("H2 needs no database password")
	}
}

func TestShouldOnlyOfferVaultWhenTheUserAlreadyHasOne(t *testing.T) {
	r := newRig(t, dockerAnswers())
	_ = r.run()
	if has(values(r.script.Questions["secrets.store"].Options), "vault") {
		t.Fatalf("Vault must not be offered without a Vault: %v", r.script.Questions["secrets.store"].Options)
	}

	a := dockerAnswers()
	a["secrets.store"] = "vault"
	refused := newRig(t, a)
	if err := refused.run(); err == nil || !strings.Contains(err.Error(), "not an option") {
		t.Fatalf("choosing Vault without one must fail: %v", err)
	}

	withVault := newRig(t, aiAnswers(map[string]any{
		"secrets.store":                "vault",
		"secret.FLOWARK_DT_READ_TOKEN": "vault:secret/flowark/dt#token",
		"secret.ANTHROPIC_API_KEY":     "vault:secret/flowark/ai#key",
	}))
	withVault.env["VAULT_ADDR"] = "https://vault.example.com"
	if err := withVault.run(); err != nil {
		t.Fatal(err)
	}
	if !has(values(withVault.script.Questions["secrets.store"].Options), "vault") {
		t.Error("with VAULT_ADDR set, Vault is offered")
	}
	if got := withVault.ctx.State.Secrets["FLOWARK_DT_READ_TOKEN"]; got != "vault:secret/flowark/dt#token" {
		t.Errorf("ref = %q", got)
	}
}

func has(list []string, s string) bool {
	for _, e := range list {
		if e == s {
			return true
		}
	}
	return false
}

func TestShouldRefuseAPastedTokenWhereAVaultPathIsExpected(t *testing.T) {
	a := aiAnswers(map[string]any{
		"secrets.store":                "vault",
		"secret.FLOWARK_DT_READ_TOKEN": "dt0s16.ABCDEFGH.0123456789abcdef0123456789abcdef",
	})
	r := newRig(t, a)
	r.env["VAULT_ADDR"] = "https://vault.example.com"
	if err := r.run(); err == nil {
		t.Fatal("a token typed where a Vault path belongs must be refused")
	}
}

func TestShouldOfferToInstallAMissingToolAndRecheck(t *testing.T) {
	a := dockerAnswers()
	a["prereq.install.docker"] = true
	r := newRig(t, a)
	r.tools.status["docker"] = prereq.Status{Detail: "DOCKER was not found."}
	r.tools.canInstall["docker"] = true
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if len(r.tools.installed) != 1 || r.tools.installed[0] != "docker" {
		t.Fatalf("installed = %v", r.tools.installed)
	}
}

func TestShouldPrintWhatToDoWhenTheUserDeclinesTheInstallation(t *testing.T) {
	a := dockerAnswers()
	a["prereq.install.docker"] = false
	a["prereq.again.docker"] = "quit"
	r := newRig(t, a)
	r.tools.status["docker"] = prereq.Status{Detail: "DOCKER was not found."}
	r.tools.canInstall["docker"] = true
	err := (&steps.Engine{Steps: mustSteps(t)}).Run(r.ctx)
	if !errors.Is(err, steps.ErrPaused) {
		t.Fatalf("err = %v, want setup paused", err)
	}
	if len(r.tools.installed) != 0 {
		t.Error("nothing may be installed without a yes")
	}
	if r.ctx.State.IsDone("prerequisites") || !r.ctx.State.IsDone("target") {
		t.Errorf("done = %v", r.ctx.State.Done)
	}
}

func TestShouldNotOfferToInstallWhatIsAlreadyInstalledButNotRunning(t *testing.T) {
	a := dockerAnswers()
	a["prereq.again.docker"] = "skip"
	r := newRig(t, a)
	r.tools.status["docker"] = prereq.Status{Found: true, Detail: "Docker is installed but not running."}
	r.tools.canInstall["docker"] = true
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if len(r.tools.installed) != 0 {
		t.Error("an installed tool must never be reinstalled")
	}
	if !r.said("not running") {
		t.Error("the reason must be shown")
	}
}

func TestShouldAskForUvOnlyWhenAiAssistIsChosenOnTheProcessTarget(t *testing.T) {
	base := map[string]any{
		"target.where": "local", "target": "processes", "version": "source", "version.sourcepath": "/work/flowark", "install.now": false, "secrets.store": "keychain", "database.kind": "h2",
		"security.cors": "http://localhost:5173", "security.seed": true, "ai.enabled": false,
	}
	plain := newRig(t, base)
	plain.tools.status["uv"] = prereq.Status{Detail: "UV was not found."}
	if err := plain.run(); err != nil {
		t.Fatalf("uv is not needed without AI Assist: %v", err)
	}

	withAI := map[string]any{}
	for k, v := range base {
		withAI[k] = v
	}
	withAI["ai.enabled"] = true
	pick(withAI, []string{"grafana"}, nil)
	withAI["llm.provider"] = "anthropic"
	withAI["ai.loglevel"] = "off"
	withAI["ai.seed.keep"] = true
	withAI["prereq.again.uv"] = "quit"
	r := newRig(t, withAI)
	r.tools.status["uv"] = prereq.Status{Detail: "UV was not found."}
	if err := (&steps.Engine{Steps: mustSteps(t)}).Run(r.ctx); !errors.Is(err, steps.ErrPaused) {
		t.Fatalf("uv is needed for AI Assist: %v", err)
	}
	if !r.ctx.State.IsDone("ai") {
		t.Error("the AI answers must be saved before the uv check")
	}
}

func TestShouldExplainWhatAiAssistCanDoForEachChosenTool(t *testing.T) {
	a := aiAnswers(map[string]any{
		"ai.FLOWARK_DD_SITE":    "datadoghq.eu",
		"ai.FLOWARK_SPLUNK_URL": "https://splunk.example.com:8089",
	})
	pick(a, []string{"datadog", "splunk"}, []string{"splunk", "grafana"})
	delete(a, "ai.FLOWARK_DT_URL")
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{"experimental", "Grafana", "deep links only", "logs_read_data", "read access to fired alerts"} {
		if !r.said(want) {
			t.Errorf("setup should have said %q; said:\n%s", want, strings.Join(r.script.Said, "\n"))
		}
	}
	if got := r.ctx.State.List("ai.tools"); len(got) != 3 {
		t.Errorf("tools = %v", got)
	}
	if r.ctx.State.Str("ai.FLOWARK_DD_SITE") != "datadoghq.eu" {
		t.Error("a non-secret value (the Datadog site) is saved as an answer")
	}
	for _, name := range []string{"FLOWARK_DD_API_KEY", "FLOWARK_DD_APP_KEY", "FLOWARK_SPLUNK_TOKEN"} {
		if _, ok := r.ctx.State.Secrets[name]; !ok {
			t.Errorf("%s must be listed as a secret to add", name)
		}
	}
}

func TestShouldOfferOnlyTheAiServicesTheAgentSupports(t *testing.T) {
	a := aiAnswers(map[string]any{"llm.provider": "openai"})
	pick(a, []string{"grafana"}, nil)
	r := newRig(t, a)
	if err := r.run(); err == nil || !strings.Contains(err.Error(), "not available") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldCollectGatewayDetailsAndListTheKeyAsASecret(t *testing.T) {
	a := aiAnswers(map[string]any{
		"llm.provider":                         "gateway",
		"llm.FLOWARK_AGENT__LLM__GATEWAY__URL": "https://llm.example.com/v1",
	})
	pick(a, []string{"grafana"}, nil)
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.ctx.State.Str("llm.FLOWARK_AGENT__LLM__GATEWAY__URL") != "https://llm.example.com/v1" {
		t.Errorf("answers = %v", r.ctx.State.Answers)
	}
	if r.ctx.State.Secrets["FLOWARK_AGENT_GATEWAY_KEY"] == "" {
		t.Error("the gateway key must be listed as a secret to add")
	}
	if !r.said("Ask the team that runs your AI gateway") {
		t.Errorf("said: %v", r.script.Said)
	}
}

func TestShouldContinueWhereItStoppedWhenRunAgain(t *testing.T) {
	r := newRig(t, dockerAnswers())
	delete(r.script.Answers, "secrets.store") // stops at the missing answer, after target, prerequisites and version
	if err := r.run(); err == nil {
		t.Fatal("expected a failure at the missing answer")
	}
	if !r.ctx.State.IsDone("version") || r.ctx.State.IsDone("secrets") {
		t.Fatalf("done = %v", r.ctx.State.Done)
	}
	asked := len(r.script.Asked)

	r.script.Answers["secrets.store"] = "envfile"
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	for _, id := range r.script.Asked[asked:] {
		if id == "target" || id == "target.where" || id == "version" {
			t.Errorf("%q was asked again after resuming", id)
		}
	}
}

func TestShouldReportWhichSecretsAreReadyAndWhichAreMissing(t *testing.T) {
	r := newRig(t, aiAnswers(nil))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	got := map[string]bool{}
	for _, s := range Secrets(r.ctx) {
		got[s.Name] = s.Present
	}
	if !got["FLOWARK_SECURITY_SECRET"] || got["FLOWARK_DT_READ_TOKEN"] {
		t.Fatalf("status = %v", got)
	}
	// the person adds the missing one, as the instructions said
	if err := StoreValue(r.ctx, "FLOWARK_DT_READ_TOKEN", "dt0s16.X.0123456789abcdef0123456789abcdef"); err != nil {
		t.Fatal(err)
	}
	for _, s := range Secrets(r.ctx) {
		if s.Name == "FLOWARK_DT_READ_TOKEN" && !s.Present {
			t.Error("after adding it, the token is ready")
		}
	}
}

func mustSteps(t *testing.T) []steps.Step {
	t.Helper()
	cat, err := catalog.Load()
	if err != nil {
		t.Fatal(err)
	}
	return Steps(cat)
}

func TestShouldAskSeparatelyForLogsMonitoringAndTraces(t *testing.T) {
	r := newRig(t, aiAnswers(nil))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	var order []string
	for _, id := range r.script.Asked {
		if strings.HasPrefix(id, "ai.tools.") {
			order = append(order, id)
		}
	}
	if strings.Join(order, ",") != "ai.tools.logs,ai.tools.apm" {
		t.Fatalf("questions = %v", order)
	}
	if !strings.Contains(r.script.Questions["ai.tools.logs"].Title, "logs") ||
		!strings.Contains(r.script.Questions["ai.tools.apm"].Title, "monitoring, APM and traces") {
		t.Errorf("each question names what it asks about")
	}
}

func TestShouldOfferEachKindOnlyTheToolsThatFitIt(t *testing.T) {
	r := newRig(t, aiAnswers(nil))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	logs := values(r.script.Questions["ai.tools.logs"].Options)
	apm := values(r.script.Questions["ai.tools.apm"].Options)
	if !has(logs, "splunk") || !has(apm, "splunk") {
		t.Errorf("Splunk is offered for both: logs=%v apm=%v", logs, apm)
	}
	if !has(apm, "jaeger") || has(logs, "jaeger") {
		t.Errorf("Jaeger is for traces only: logs=%v apm=%v", logs, apm)
	}
	if has(logs, "newrelic") || has(apm, "newrelic") {
		t.Error("a tool Flowark builds no links for is not offered")
	}
	var lokiLabel string
	for _, o := range r.script.Questions["ai.tools.logs"].Options {
		if o.Value == "grafana" {
			lokiLabel = o.Label
		}
	}
	if lokiLabel != "Grafana Loki" {
		t.Errorf("a tool is named for what it does in that kind: %q", lokiLabel)
	}
}

func TestShouldGuideEachToolOnceEvenWhenItIsUsedForSeveralKinds(t *testing.T) {
	a := aiAnswers(nil)
	pick(a, []string{"dynatrace"}, []string{"dynatrace"})
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	count := 0
	for _, s := range r.script.Said {
		if strings.Contains(s, "Create a read-only credential for Dynatrace") {
			count++
		}
	}
	if count != 1 {
		t.Errorf("the credential guide was shown %d times", count)
	}
	if !r.said("Dynatrace, for logs, monitoring, APM and traces:") {
		t.Errorf("the tool is introduced with the kinds it is used for: %v", r.script.Said)
	}
	if got := r.ctx.State.List("ai.tools"); len(got) != 1 {
		t.Errorf("the union of tools has each once: %v", got)
	}
}

func TestShouldSayWhichKindsAiAssistReadsAndWhichStayDeepLinks(t *testing.T) {
	a := aiAnswers(map[string]any{"ai.FLOWARK_SPLUNK_URL": "https://splunk.example.com:8089"})
	pick(a, []string{"splunk"}, []string{"splunk", "jaeger"})
	delete(a, "ai.FLOWARK_DT_URL")
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if !r.said("Jaeger, for monitoring, APM and traces:") || !r.said("deep links only") {
		t.Errorf("Jaeger is links only: %v", r.script.Said)
	}
	if r.said("stay deep links only") {
		t.Error("Splunk is read for both kinds it was picked for, so nothing is left as links")
	}

	b := aiAnswers(map[string]any{"ai.FLOWARK_DD_SITE": "datadoghq.com"})
	pick(b, []string{"datadog"}, nil)
	delete(b, "ai.FLOWARK_DT_URL")
	r2 := newRig(t, b)
	if err := r2.run(); err != nil {
		t.Fatal(err)
	}
	if r2.said("stay deep links only") {
		t.Error("Datadog is read for logs")
	}
}

func TestShouldAllowNoToolsForAKind(t *testing.T) {
	a := aiAnswers(nil)
	pick(a, []string{"dynatrace"}, nil)
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if got := r.ctx.State.List("ai.tools.apm"); len(got) != 0 {
		t.Errorf("apm = %v", got)
	}
	if r.said("    monitoring, APM and traces:") {
		t.Error("the review lists only the kinds that have a tool")
	}
	if !r.said("    logs:") {
		t.Error("the review lists the kinds that have a tool")
	}
}

func TestShouldOfferToSkipTheDemoDataWhenTheUserPicksTheirOwnTools(t *testing.T) {
	r := newRig(t, aiAnswers(map[string]any{"ai.seed.keep": false}))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.ctx.State.Bool("security.seed") || !r.asked("ai.seed.keep") {
		t.Errorf("seed = %v asked = %v", r.ctx.State.Bool("security.seed"), r.script.Asked)
	}
	b := dockerAnswers()
	b["ai.enabled"] = false
	r2 := newRig(t, b)
	if err := r2.run(); err != nil || r2.asked("ai.seed.keep") || !r2.ctx.State.Bool("security.seed") {
		t.Errorf("without tools the demo choice stays: %v", err)
	}
}
