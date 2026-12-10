package secrets

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/zalando/go-keyring"
)

func TestShouldRemoveAKeychainEntryAndNotMindAMissingOne(t *testing.T) {
	keyring.MockInit()
	ref, _ := (KeychainStore{}).Put("gone", "value-12345")
	if done, err := Remove(ref, ""); !done || err != nil {
		t.Fatalf("%v %v", done, err)
	}
	if _, err := keyring.Get(ServiceName, "gone"); err == nil {
		t.Error("the entry must be gone")
	}
	if done, err := Remove(ref, ""); !done || err != nil {
		t.Errorf("removing it again is fine: %v %v", done, err)
	}
}

func TestShouldRemoveOnlyTheNamedLineOfAnEnvFile(t *testing.T) {
	path := filepath.Join(t.TempDir(), ".env")
	_ = os.WriteFile(path, []byte("# keep\nA=1\nB=2\nAB=3\n"), 0o600)
	if done, err := Remove("env:A", path); !done || err != nil {
		t.Fatalf("%v %v", done, err)
	}
	got, _ := os.ReadFile(path)
	if string(got) != "# keep\nB=2\nAB=3\n" {
		t.Errorf("file:\n%s", got)
	}
}

func TestShouldNotTouchWhatItDoesNotOwn(t *testing.T) {
	for _, ref := range []Ref{"vault:secret/x#k", Ref("file:" + filepath.Join(t.TempDir(), "key"))} {
		done, err := Remove(ref, "")
		if done || err != nil {
			t.Errorf("%s: %v %v", ref, done, err)
		}
	}
	if _, err := Remove("nonsense", ""); err == nil || strings.Contains(err.Error(), "value") {
		t.Errorf("a bad reference is an error: %v", err)
	}
}
