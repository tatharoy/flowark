package cli

import (
	"bytes"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/prereq"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/zalando/go-keyring"
)

type okTools struct{}

func (okTools) Check(id string) prereq.Status {
	return prereq.Status{Found: true, OK: true, Version: "9"}
}
func (okTools) InstallCommand(string) ([]string, string, bool) { return nil, "", false }
func (okTools) Install([]string) error                         { return nil }
func (okTools) Name(id string) string                          { return strings.ToUpper(id) }

type harness struct {
	out   *bytes.Buffer
	dir   string
	state string
	root  func(args ...string) error
	p     *prompt.Scripted
}

func newHarness(t *testing.T, answers map[string]any) *harness {
	t.Helper()
	keyring.MockInit()
	dir := t.TempDir()
	h := &harness{out: &bytes.Buffer{}, dir: dir, state: filepath.Join(dir, "state.yaml"), p: &prompt.Scripted{Answers: answers}}
	envFile := filepath.Join(dir, "flowark.env")
	h.root = func(args ...string) error {
		cmd := NewRoot(Deps{
			Out: h.out, StatePath: h.state, Version: "9.9.9",
			Prompter: func() prompt.Prompter { return h.p },
			Env: func() steps.Env {
				return steps.Env{GOOS: "linux", Tools: okTools{}, EnvFile: secrets.EnvFileStore{Path: envFile}, Resolver: &secrets.Resolver{EnvFile: envFile}}
			},
		})
		cmd.SetArgs(args)
		return cmd.Execute()
	}
	return h
}

// heard is everything setup said to the person: through the prompter in these tests, to the output in the real tool.
func (h *harness) heard() string { return strings.Join(h.p.Said, "\n") + h.out.String() }

func dockerAnswers() map[string]any {
	return map[string]any{
		"target.where": "local", "target": "docker", "version": "release", "secrets.store": "envfile",
		"security.cors": "http://localhost:5173", "security.seed": true, "ai.enabled": false,
	}
}

func TestShouldListEveryCommandInHelp(t *testing.T) {
	h := newHarness(t, nil)
	if err := h.root("--help"); err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{"setup", "doctor", "config", "version"} {
		if !strings.Contains(h.out.String(), want) {
			t.Errorf("help does not mention %q:\n%s", want, h.out)
		}
	}
}

func TestShouldNotAdvertiseTheAnswersFlag(t *testing.T) {
	h := newHarness(t, nil)
	if err := h.root("setup", "--help"); err != nil {
		t.Fatal(err)
	}
	if strings.Contains(h.out.String(), "--answers") {
		t.Errorf("--answers is for tests and CI and must stay hidden:\n%s", h.out)
	}
	if !strings.Contains(h.out.String(), "--restart") {
		t.Errorf("--restart must be documented:\n%s", h.out)
	}
}

func TestShouldRunSetupToTheEndAndRememberIt(t *testing.T) {
	h := newHarness(t, dockerAnswers())
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(h.heard(), "Step 1 of 9") {
		t.Errorf("each step is announced:\n%s", h.heard())
	}
	st, _ := state.Load(h.state)
	if !st.Bool("setup.complete") {
		t.Fatalf("answers = %v", st.Answers)
	}

	h.p.Said = nil
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(h.heard(), "Setup is complete") {
		t.Errorf("a finished setup says so:\n%s", h.heard())
	}
}

func TestShouldOfferToContinueWhereItStopped(t *testing.T) {
	answers := dockerAnswers()
	delete(answers, "security.cors") // setup fails at the address question, after target, prerequisites, version, secrets, database
	h := newHarness(t, answers)
	if err := h.root("setup"); err == nil {
		t.Fatal("expected the missing answer to stop setup")
	}

	answers["security.cors"] = "http://localhost:5173"
	answers["setup.resume"] = "continue"
	h.out.Reset()
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	if !contains(h.p.Asked, "setup.resume") {
		t.Errorf("the person must be asked whether to continue: %v", h.p.Asked)
	}
	st, _ := state.Load(h.state)
	if !st.Bool("setup.complete") {
		t.Fatal("setup should have finished")
	}
}

func TestShouldStartOverWithRestart(t *testing.T) {
	h := newHarness(t, dockerAnswers())
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	st, _ := state.Load(h.state)
	first := st.Secrets["FLOWARK_SECURITY_SECRET"]
	if first == "" {
		t.Fatal("no security key reference")
	}

	asked := len(h.p.Asked)
	if err := h.root("setup", "--restart"); err != nil {
		t.Fatal(err)
	}
	if !contains(h.p.Asked[asked:], "target") {
		t.Error("restart must ask every question again")
	}
}

func TestShouldReadAnswersFromAFile(t *testing.T) {
	h := newHarness(t, nil)
	file := filepath.Join(h.dir, "answers.yaml")
	_ = os.WriteFile(file, []byte("target.where: local\ntarget: docker\nversion: release\nsecrets.store: envfile\nsecurity.cors: http://localhost:5173\nsecurity.seed: true\nai.enabled: false\n"), 0o600)
	h.p = &prompt.Scripted{} // the file must replace this prompter
	if err := h.root("setup", "--answers", file); err != nil {
		t.Fatal(err)
	}
	st, _ := state.Load(h.state)
	if !st.Bool("setup.complete") {
		t.Fatalf("answers = %v", st.Answers)
	}
}

func TestShouldShowSavedAnswersWithoutSecretValues(t *testing.T) {
	a := dockerAnswers()
	h := newHarness(t, a)
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	h.out.Reset()
	if err := h.root("config", "show"); err != nil {
		t.Fatal(err)
	}
	out := h.out.String()
	if !strings.Contains(out, "target: docker") || !strings.Contains(out, "FLOWARK_SECURITY_SECRET -> env:FLOWARK_SECURITY_SECRET") {
		t.Errorf("config show:\n%s", out)
	}
	env, _ := os.ReadFile(filepath.Join(h.dir, "flowark.env"))
	for _, line := range strings.Split(string(env), "\n") {
		if _, v, ok := strings.Cut(line, "="); ok && len(v) > 8 && strings.Contains(out, v) {
			t.Fatalf("config show printed a secret value: %s", v)
		}
	}
}

func TestShouldReportEveryToolInDoctor(t *testing.T) {
	h := newHarness(t, nil)
	if err := h.root("doctor"); err != nil {
		t.Fatal(err)
	}
	for _, id := range prereq.All {
		if !strings.Contains(h.out.String(), strings.ToUpper(id)) {
			t.Errorf("doctor does not mention %s:\n%s", id, h.out)
		}
	}
}

func TestShouldWelcomeThePersonWithABannerAndTwoLinesAboutFlowark(t *testing.T) {
	h := newHarness(t, dockerAnswers())
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	heard := h.heard()
	if !strings.HasPrefix(heard, "#####  #      #####") {
		t.Errorf("setup starts with the block letters:\n%.200s", heard)
	}
	for _, want := range []string{"Welcome to flowcli", "Flowark links you straight to the right logs", "flowcli sets it up with you", "More about Flowark: https://github.com/tatharoy/flowark"} {
		if !strings.Contains(heard, want) {
			t.Errorf("missing %q", want)
		}
	}
	if strings.Index(heard, "Welcome to flowcli") > strings.Index(heard, "Step 1 of 9") {
		t.Error("the welcome comes before the first question")
	}
}

func TestShouldDrawTheNameInFiveRows(t *testing.T) {
	b := Banner("https://example.com/home")
	for i := 0; i < 5; i++ {
		if strings.TrimSpace(b[i]) == "" || len(b[i]) > 47 {
			t.Errorf("row %d = %q", i, b[i])
		}
	}
}

func TestShouldStoreASecretTheUserAddsWithoutPrintingIt(t *testing.T) {
	a := dockerAnswers()
	a["secrets.store"] = "keychain"
	a["ai.enabled"] = true
	a["ai.tools.logs"] = []string{"grafana"}
	a["ai.tools.monitoring"] = []string{}
	a["ai.tools.traces"] = []string{}
	a["llm.provider"] = "anthropic"
	a["ai.loglevel"] = "off"
	h := newHarness(t, a)
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}

	h.out.Reset()
	h.p.Answers["secret.value"] = "sk-ant-api03-SUPERSECRETVALUE1"
	if err := h.root("secret", "set", "ANTHROPIC_API_KEY"); err != nil {
		t.Fatal(err)
	}
	if strings.Contains(h.heard(), "SUPERSECRETVALUE1") {
		t.Fatalf("the value was printed:\n%s", h.heard())
	}
	if !strings.Contains(h.out.String(), "Stored ANTHROPIC_API_KEY in keychain") {
		t.Errorf("output: %s", h.out)
	}
	got, err := (&secrets.Resolver{}).Resolve("keychain:flowark/ANTHROPIC_API_KEY")
	if err != nil || got != "sk-ant-api03-SUPERSECRETVALUE1" {
		t.Fatalf("keychain: %q %v", got, err)
	}
	data, _ := os.ReadFile(h.state)
	if strings.Contains(string(data), "SUPERSECRETVALUE1") {
		t.Fatal("the state file holds the secret")
	}

	h.out.Reset()
	if err := h.root("doctor"); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(h.out.String(), "ready          ANTHROPIC_API_KEY") {
		t.Errorf("doctor should now show the key as ready:\n%s", h.out)
	}
}

func TestShouldRefuseASecretThatTheSetupDoesNotNeed(t *testing.T) {
	h := newHarness(t, dockerAnswers())
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	h.p.Answers["secret.value"] = "whatever-123456"
	if err := h.root("secret", "set", "NOT_A_SECRET_OF_MINE"); err == nil || !strings.Contains(err.Error(), "not a secret your setup needs") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldListMissingSecretsInDoctor(t *testing.T) {
	a := dockerAnswers()
	a["ai.enabled"] = true
	a["ai.tools.logs"] = []string{"grafana"}
	a["ai.tools.monitoring"] = []string{}
	a["ai.tools.traces"] = []string{}
	a["llm.provider"] = "anthropic"
	a["ai.loglevel"] = "off"
	h := newHarness(t, a)
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	h.out.Reset()
	if err := h.root("doctor"); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(h.out.String(), "not added yet  ANTHROPIC_API_KEY") {
		t.Errorf("doctor:\n%s", h.out)
	}
}

func TestShouldPrintTheVersion(t *testing.T) {
	h := newHarness(t, nil)
	if err := h.root("version"); err != nil {
		t.Fatal(err)
	}
	if strings.TrimSpace(h.out.String()) != "flowcli 9.9.9" {
		t.Errorf("version output %q", h.out)
	}
}

func contains(list []string, s string) bool {
	for _, e := range list {
		if e == s {
			return true
		}
	}
	return false
}
