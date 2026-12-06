package setup

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
	"github.com/zalando/go-keyring"
)

// finishedSetup runs a whole setup (envfile store, AI Assist on with an Anthropic key still to add) and returns the rig and its fake Compose.
func finishedSetup(t *testing.T, left docker.Existing) (*rig, *fakeCompose) {
	t.Helper()
	r := newRig(t, aiAnswers(nil))
	f := &fakeCompose{}
	r.ctx.Env.Compose = f
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	// the person adds their own key, as the instructions said
	if err := StoreValue(r.ctx, "ANTHROPIC_API_KEY", "sk-ant-api03-abcdefghijkl"); err != nil {
		t.Fatal(err)
	}
	f.existing = left
	r.script.Said = nil
	return r, f
}

func envLines(t *testing.T, r *rig) string {
	t.Helper()
	data, _ := os.ReadFile(filepath.Join(r.dir, ".env"))
	return string(data)
}

var leftovers = docker.Existing{
	Containers: []string{"flowark-api-postgres-1 (Exited (0) 2 minutes ago)", "flowark-db-1 (Exited (0) 2 minutes ago)"},
	Volume:     "flowark_pgdata",
}

func TestShouldAskNothingWhenThereIsNoEarlierSetup(t *testing.T) {
	r := newRig(t, map[string]any{})
	f := &fakeCompose{}
	r.ctx.Env.Compose = f
	res, err := HandleExisting(r.ctx, false)
	if err != nil || !res.Proceed || res.Reset {
		t.Fatalf("%+v %v", res, err)
	}
	if len(r.script.Asked) != 0 {
		t.Errorf("a first setup asks nothing: %v", r.script.Asked)
	}
}

func TestShouldNotAskAboutAnUnfinishedSetupWithNothingLeftInDocker(t *testing.T) {
	r := newRig(t, map[string]any{})
	r.ctx.Env.Compose = &fakeCompose{}
	r.ctx.State.MarkDone("target")
	res, err := HandleExisting(r.ctx, false)
	if err != nil || !res.Proceed || len(r.script.Asked) != 0 {
		t.Fatalf("an unfinished setup just resumes: %+v %v asked=%v", res, err, r.script.Asked)
	}
}

func TestShouldTellWhatWasFoundAndLeaveItAloneWhenKept(t *testing.T) {
	r, f := finishedSetup(t, leftovers)
	r.script.Answers["existing.action"] = "keep"
	res, err := HandleExisting(r.ctx, false)
	if err != nil || res.Proceed {
		t.Fatalf("%+v %v", res, err)
	}
	for _, want := range []string{"A Flowark setup already exists", "setup is complete", "flowark-api-postgres-1", "the Docker volume flowark_pgdata", "ANTHROPIC_API_KEY", "Nothing was changed"} {
		if !r.said(want) {
			t.Errorf("missing %q in:\n%s", want, strings.Join(r.script.Said, "\n"))
		}
	}
	if len(f.removed) != 0 || !r.ctx.State.Bool("setup.complete") {
		t.Error("keeping it changes nothing")
	}
}

func TestShouldDeleteTheAnswersAndTheStoredSecretsWhenThereIsNoDatabaseVolume(t *testing.T) {
	r, f := finishedSetup(t, docker.Existing{})
	r.script.Answers["existing.action"] = "delete"
	res, err := HandleExisting(r.ctx, false)
	if err != nil || !res.Proceed || !res.Reset {
		t.Fatalf("%+v %v", res, err)
	}
	if r.asked("existing.keepdata") {
		t.Error("with no database volume there is no data to ask about")
	}
	if len(f.removed) != 0 {
		t.Error("nothing was left in Docker, so nothing is removed there")
	}
	if len(r.ctx.State.Done) != 0 || len(r.ctx.State.Secrets) != 0 {
		t.Errorf("state not reset: done=%v secrets=%v", r.ctx.State.Done, r.ctx.State.Secrets)
	}
	if strings.Contains(envLines(t, r), "=") {
		t.Errorf("the stored secrets must be removed from the .env file:\n%s", envLines(t, r))
	}
}

func TestShouldKeepTheDatabaseVolumeAndItsPasswordAndKeyWhenAsked(t *testing.T) {
	r, f := finishedSetup(t, leftovers)
	r.script.Answers["existing.action"] = "delete"
	r.script.Answers["existing.keepdata"] = true
	res, err := HandleExisting(r.ctx, false)
	if err != nil || !res.Proceed || !res.Reset {
		t.Fatalf("%+v %v", res, err)
	}
	if len(f.removed) != 1 || f.removed[0] != true {
		t.Errorf("containers go, the volume stays: %v", f.removed)
	}
	if r.asked("existing.sure") {
		t.Error("nothing irreversible happens when the data is kept")
	}
	s := r.ctx.State
	if len(s.Done) != 0 || s.Bool("setup.complete") {
		t.Errorf("the answers are forgotten: %v", s.Done)
	}
	for _, name := range databaseSecrets {
		if s.Secrets[name] == "" || !s.Bool("secretgen."+name) {
			t.Errorf("%s must stay, with the note that flowcli created it", name)
		}
	}
	if _, ok := s.Secrets["ANTHROPIC_API_KEY"]; ok {
		t.Error("the other secrets are forgotten")
	}
	env := envLines(t, r)
	if !strings.Contains(env, "FLOWARK_PG_PASSWORD=") || !strings.Contains(env, "FLOWARK_SECURITY_SECRET=") {
		t.Errorf("the kept secrets keep their values:\n%s", env)
	}
	if strings.Contains(env, "ANTHROPIC_API_KEY") {
		t.Errorf("the other stored secrets are removed:\n%s", env)
	}
	if !r.said("Kept the database password and the security key") {
		t.Errorf("said: %v", r.script.Said)
	}
}

func TestShouldNotGenerateNewDatabaseSecretsWhenTheDataWasKept(t *testing.T) {
	r, _ := finishedSetup(t, leftovers)
	before := envLines(t, r)
	r.script.Answers["existing.action"] = "delete"
	r.script.Answers["existing.keepdata"] = true
	if _, err := HandleExisting(r.ctx, false); err != nil {
		t.Fatal(err)
	}
	// the setup that follows
	r.ctx.State.MarkDone("nothing")
	r.ctx.State.Done = nil
	for k, v := range dockerAnswers() {
		r.script.Answers[k] = v
	}
	r.script.Answers["ai.enabled"] = false
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	for _, name := range databaseSecrets {
		for _, line := range strings.Split(before, "\n") {
			if strings.HasPrefix(line, name+"=") && !strings.Contains(envLines(t, r), line) {
				t.Errorf("%s changed: the kept database would no longer open", name)
			}
		}
	}
}

func TestShouldDeleteTheDatabaseDataOnlyAfterAClearSecondQuestion(t *testing.T) {
	r, f := finishedSetup(t, leftovers)
	r.script.Answers["existing.action"] = "delete"
	r.script.Answers["existing.keepdata"] = false
	r.script.Answers["existing.sure"] = true
	res, err := HandleExisting(r.ctx, false)
	if err != nil || !res.Proceed {
		t.Fatalf("%+v %v", res, err)
	}
	if len(f.removed) != 1 || f.removed[0] != false {
		t.Errorf("the volume is removed too: %v", f.removed)
	}
	if len(r.ctx.State.Secrets) != 0 || strings.Contains(envLines(t, r), "=") {
		t.Errorf("every secret goes with the data:\n%s", envLines(t, r))
	}
	if !strings.Contains(r.script.Questions["existing.keepdata"].Help, "demo data") {
		t.Error("the question says what is lost")
	}
}

func TestShouldChangeNothingWhenTheDeletionOfDataIsNotConfirmed(t *testing.T) {
	r, f := finishedSetup(t, leftovers)
	r.script.Answers["existing.action"] = "delete"
	r.script.Answers["existing.keepdata"] = false
	r.script.Answers["existing.sure"] = false
	res, err := HandleExisting(r.ctx, false)
	if err != nil || res.Proceed {
		t.Fatalf("%+v %v", res, err)
	}
	if len(f.removed) != 0 || !r.ctx.State.Bool("setup.complete") || !strings.Contains(envLines(t, r), "ANTHROPIC_API_KEY=") {
		t.Error("declining the last question must leave everything as it was")
	}
}

func TestShouldFindContainersEvenWhenNoAnswersAreSaved(t *testing.T) {
	r := newRig(t, map[string]any{"existing.action": "delete", "existing.keepdata": false, "existing.sure": true})
	f := &fakeCompose{existing: leftovers}
	r.ctx.Env.Compose = f
	res, err := HandleExisting(r.ctx, false)
	if err != nil || !res.Proceed || len(f.removed) != 1 {
		t.Fatalf("%+v %v removed=%v", res, err, f.removed)
	}
}

func TestShouldCarryOnWithAnUnfinishedSetupWhenKept(t *testing.T) {
	r := newRig(t, map[string]any{"existing.action": "keep"})
	r.ctx.Env.Compose = &fakeCompose{existing: leftovers}
	r.ctx.State.MarkDone("target")
	res, err := HandleExisting(r.ctx, false)
	if err != nil || !res.Proceed || res.Reset {
		t.Fatalf("%+v %v", res, err)
	}
}

func TestShouldTreatRestartAsAQuestionAboutWhatToDelete(t *testing.T) {
	r, f := finishedSetup(t, docker.Existing{})
	r.script.Answers["existing.action"] = "keep"
	res, err := HandleExisting(r.ctx, true)
	if err != nil || res.Proceed || len(f.removed) != 0 {
		t.Fatalf("keeping on --restart cancels it: %+v %v", res, err)
	}
	if !r.asked("existing.action") {
		t.Error("restart asks what to do with the earlier setup")
	}
}

func TestShouldRemoveKeychainSecretsToo(t *testing.T) {
	a := aiAnswers(map[string]any{"secrets.store": "keychain"})
	r := newRig(t, a)
	r.ctx.Env.Compose = &fakeCompose{}
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if err := StoreValue(r.ctx, "ANTHROPIC_API_KEY", "sk-ant-api03-abcdefghijkl"); err != nil {
		t.Fatal(err)
	}
	if v, err := keyring.Get("flowark", "ANTHROPIC_API_KEY"); err != nil || v == "" {
		t.Fatalf("the key is in the keychain before: %q %v", v, err)
	}
	r.script.Answers["existing.action"] = "delete"
	if _, err := HandleExisting(r.ctx, false); err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{"ANTHROPIC_API_KEY", "FLOWARK_SECURITY_SECRET"} {
		if _, err := keyring.Get("flowark", name); err == nil {
			t.Errorf("%s is still in the keychain", name)
		}
	}
}

func TestShouldLeaveSecretsItDoesNotOwnWhereTheyAre(t *testing.T) {
	r := newRig(t, map[string]any{"existing.action": "delete"})
	r.ctx.Env.Compose = &fakeCompose{}
	r.ctx.State.Set("setup.complete", true)
	_ = r.ctx.State.SetSecretRef("SPLUNK_TOKEN", "vault:secret/flowark/splunk#token")
	if _, err := HandleExisting(r.ctx, false); err != nil {
		t.Fatal(err)
	}
	if !r.said("Left in place, because flowcli does not own them: SPLUNK_TOKEN") {
		t.Errorf("said: %v", r.script.Said)
	}
}

func TestShouldStopWhenTheUserPressesCtrlCAtTheQuestion(t *testing.T) {
	r := newRig(t, map[string]any{})
	r.ctx.Env.Compose = &fakeCompose{existing: leftovers}
	r.ctx.Prompter = abortingPrompter{r.script}
	_, err := HandleExisting(r.ctx, false)
	if err != prompt.ErrAborted {
		t.Fatalf("err = %v", err)
	}
}

type abortingPrompter struct{ *prompt.Scripted }

func (abortingPrompter) Select(prompt.Question) (string, error) { return "", prompt.ErrAborted }
