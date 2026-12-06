package setup

import (
	"strings"
	"testing"
)

func TestShouldSayWhoCreatedEachSecretAndWhatIsStillToAdd(t *testing.T) {
	r := newRig(t, aiAnswers(nil))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	labels := map[string]string{}
	for _, s := range Secrets(r.ctx) {
		labels[s.Name] = s.Label()
	}
	if labels["FLOWARK_SECURITY_SECRET"] != "created by flowcli" || labels["FLOWARK_PG_PASSWORD"] != "created by flowcli" {
		t.Errorf("flowcli's own secrets: %v", labels)
	}
	if labels["ANTHROPIC_API_KEY"] != "not added yet" {
		t.Errorf("the person's key is still to add: %v", labels)
	}
	if err := StoreValue(r.ctx, "ANTHROPIC_API_KEY", "sk-ant-api03-abcdefghijkl"); err != nil {
		t.Fatal(err)
	}
	for _, s := range Secrets(r.ctx) {
		if s.Name == "ANTHROPIC_API_KEY" && s.Label() != "stored" {
			t.Errorf("a key the person added is stored, not ready: %q", s.Label())
		}
	}
}

func TestShouldNeverCallSomethingReadyBecauseThatSoundsLikeEverythingIs(t *testing.T) {
	r := newRig(t, aiAnswers(nil))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	for _, said := range r.script.Said {
		if strings.Contains(said, "    FLOWARK") && strings.HasSuffix(strings.TrimSpace(said), "ready") {
			t.Errorf("a secret row must not just say ready: %q", said)
		}
	}
}

func TestShouldEndTheReviewWithWhatTheSecurityKeyIsFor(t *testing.T) {
	r := newRig(t, dockerAnswers())
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	last := r.script.Said[len(r.script.Said)-1]
	for _, want := range []string{"FLOWARK_SECURITY_SECRET", "encrypts the secrets Flowark stores", "Back it up", "can no longer be read"} {
		if !strings.Contains(last, want) {
			t.Errorf("the last line of setup must explain the key (missing %q): %q", want, last)
		}
	}
}

func TestShouldPutTheAddLaterListBeforeTheClosingNote(t *testing.T) {
	r := newRig(t, aiAnswers(nil))
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	joined := strings.Join(r.script.Said, "\n")
	add := strings.Index(joined, "At the end of the installation, add what is still missing")
	note := strings.Index(joined, "About FLOWARK_SECURITY_SECRET")
	if add < 0 || note < 0 || add > note {
		t.Errorf("order wrong: add=%d note=%d", add, note)
	}
}
