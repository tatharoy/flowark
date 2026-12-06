package state

import "testing"

func TestShouldForgetEverythingExceptTheNamedSecrets(t *testing.T) {
	s := &State{}
	s.Set("target", "docker")
	s.MarkDone("target")
	s.MarkInteractive("target")
	_ = s.SetSecretRef("DB", "keychain:flowark/DB")
	_ = s.SetSecretRef("KEY", "keychain:flowark/KEY")
	_ = s.SetSecretRef("OTHER", "keychain:flowark/OTHER")
	s.Set("secretgen.DB", true)
	s.Set("secretgen.OTHER", true)

	s.ResetKeeping("DB", "KEY", "MISSING")

	if len(s.Done) != 0 || len(s.Interactive) != 0 || s.Str("target") != "" {
		t.Errorf("answers and progress are forgotten: %+v", s)
	}
	if s.Secrets["DB"] == "" || s.Secrets["KEY"] == "" || len(s.Secrets) != 2 {
		t.Errorf("secrets = %v", s.Secrets)
	}
	if !s.Bool("secretgen.DB") || s.Bool("secretgen.KEY") || s.Bool("secretgen.OTHER") {
		t.Errorf("the note that flowcli created it stays only for what is kept: %v", s.Answers)
	}
}
