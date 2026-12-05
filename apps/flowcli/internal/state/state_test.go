package state

import (
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
)

func TestShouldReturnEmptyStateWhenNoFileExists(t *testing.T) {
	s, err := Load(filepath.Join(t.TempDir(), "state.yaml"))
	if err != nil {
		t.Fatal(err)
	}
	if len(s.Done) != 0 || len(s.Answers) != 0 {
		t.Fatalf("expected an empty state, got %+v", s)
	}
}

func TestShouldRoundTripAnswersAndDoneSteps(t *testing.T) {
	path := filepath.Join(t.TempDir(), "sub", "state.yaml")
	s, _ := Load(path)
	s.Set("target", "docker")
	s.Set("ai.tools", []string{"dynatrace", "splunk"})
	s.Set("ai.enabled", true)
	s.MarkDone("target")
	if err := s.Save(); err != nil {
		t.Fatal(err)
	}

	again, err := Load(path)
	if err != nil {
		t.Fatal(err)
	}
	if again.Str("target") != "docker" {
		t.Errorf("target = %q", again.Str("target"))
	}
	if got := again.List("ai.tools"); len(got) != 2 || got[1] != "splunk" {
		t.Errorf("ai.tools = %v", got)
	}
	if !again.Bool("ai.enabled") {
		t.Error("ai.enabled should be true")
	}
	if !again.IsDone("target") || again.IsDone("database") {
		t.Errorf("done = %v", again.Done)
	}
}

func TestShouldNotDuplicateDoneSteps(t *testing.T) {
	s := &State{}
	s.MarkDone("a")
	s.MarkDone("a")
	if len(s.Done) != 1 {
		t.Fatalf("done = %v", s.Done)
	}
}

func TestShouldForgetStepsFromTheGivenOneOn(t *testing.T) {
	s := &State{}
	s.MarkDone("a")
	s.MarkDone("b")
	s.MarkDone("c")
	s.ForgetFrom([]string{"a", "b", "c"}, "b")
	if !s.IsDone("a") || s.IsDone("b") || s.IsDone("c") {
		t.Fatalf("done = %v", s.Done)
	}
}

func TestShouldRefuseToStoreAValueThatLooksLikeASecret(t *testing.T) {
	s := &State{}
	for _, v := range []string{"dt0s16.ABCDEFGH.0123456789abcdef0123456789abcdef", "sk-ant-api03-abcdefghijklmnop"} {
		if err := s.SetSecretRef("x", v); err == nil {
			t.Errorf("%q must be refused as a secret reference", v)
		}
	}
	if err := s.SetSecretRef("x", "keychain:flowark/x"); err != nil {
		t.Errorf("a reference must be accepted: %v", err)
	}
}

func TestShouldWriteTheStateFilePrivately(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("file modes are not meaningful on Windows")
	}
	path := filepath.Join(t.TempDir(), "state.yaml")
	s, _ := Load(path)
	s.Set("a", "b")
	if err := s.Save(); err != nil {
		t.Fatal(err)
	}
	info, _ := os.Stat(path)
	if info.Mode().Perm() != 0o600 {
		t.Fatalf("mode = %v", info.Mode().Perm())
	}
}

func TestShouldReportACorruptStateFile(t *testing.T) {
	path := filepath.Join(t.TempDir(), "state.yaml")
	_ = os.WriteFile(path, []byte("answers: [unclosed"), 0o600)
	if _, err := Load(path); err == nil || !strings.Contains(err.Error(), path) {
		t.Fatalf("expected an error naming the file, got %v", err)
	}
}

func TestShouldUseFlowarkHomeWhenSet(t *testing.T) {
	t.Setenv("FLOWARK_HOME", filepath.Join(t.TempDir(), "home"))
	if got := Home(); !strings.HasSuffix(got, "home") {
		t.Fatalf("home = %q", got)
	}
}
