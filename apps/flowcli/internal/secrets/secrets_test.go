package secrets

import (
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/zalando/go-keyring"
)

func TestShouldParseEveryKindOfReference(t *testing.T) {
	cases := map[string]Scheme{
		"keychain:flowark/dt":         Keychain,
		"env:FLOWARK_DT_READ_TOKEN":   Env,
		"file:/var/run/secrets/key":   File,
		"vault:secret/flowark/ai#key": Vault,
	}
	for ref, want := range cases {
		got, rest, err := Parse(ref)
		if err != nil || got != want || rest == "" {
			t.Errorf("Parse(%q) = %v, %q, %v", ref, got, rest, err)
		}
	}
}

func TestShouldRefuseAnUnknownOrEmptyReference(t *testing.T) {
	for _, ref := range []string{"", "plain", "aws:foo", "env:"} {
		if _, _, err := Parse(ref); err == nil {
			t.Errorf("Parse(%q) should fail", ref)
		}
	}
}

func TestShouldRecogniseTokenShapedValues(t *testing.T) {
	secret := []string{
		"dt0s16.ABCDEFGH.0123456789abcdef0123456789abcdef",
		"sk-ant-api03-abcdefghijklmnop",
		"AIzaSyA1234567890abcdefghijklmnop",
		"eyJhbGciOiJIUzI1NiJ9abc.eyJzdWIiOiIxMjM0NTY3ODkwIn0abc.signature",
		"0123456789abcdef0123456789abcdef",
	}
	for _, v := range secret {
		if !LooksLikeSecret(v) {
			t.Errorf("%q should look like a secret", v)
		}
	}
	for _, v := range []string{"env:FLOWARK_DT_READ_TOKEN", "keychain:flowark/x", "datadoghq.com", "https://abc.apps.dynatrace.com"} {
		if LooksLikeSecret(v) {
			t.Errorf("%q should not look like a secret", v)
		}
	}
}

func TestShouldRedactSecretValuesInText(t *testing.T) {
	got := Redact("token=abcd1234secret and again abcd1234secret", "abcd1234secret", "ab")
	if strings.Contains(got, "abcd1234secret") || !strings.Contains(got, "***") {
		t.Fatalf("got %q", got)
	}
	if !strings.Contains(got, "token") {
		t.Fatalf("surrounding text lost: %q", got)
	}
}

func TestShouldStoreAndResolveFromTheKeychain(t *testing.T) {
	keyring.MockInit()
	ref, err := (KeychainStore{}).Put("dynatrace", "s3cr3t-value")
	if err != nil {
		t.Fatal(err)
	}
	if ref != "keychain:flowark/dynatrace" {
		t.Fatalf("ref = %q", ref)
	}
	got, err := (&Resolver{}).Resolve(ref)
	if err != nil || got != "s3cr3t-value" {
		t.Fatalf("got %q, %v", got, err)
	}
}

func TestShouldWriteAnEnvFilePrivatelyAndKeepOtherLines(t *testing.T) {
	path := filepath.Join(t.TempDir(), ".env")
	_ = os.WriteFile(path, []byte("# keep me\nOTHER=1\nFLOWARK_DT_READ_TOKEN=old\n"), 0o600)
	store := EnvFileStore{Path: path}
	ref, err := store.Put("FLOWARK_DT_READ_TOKEN", "new-value")
	if err != nil {
		t.Fatal(err)
	}
	if ref != "env:FLOWARK_DT_READ_TOKEN" {
		t.Fatalf("ref = %q", ref)
	}
	data, _ := os.ReadFile(path)
	text := string(data)
	if !strings.Contains(text, "# keep me") || !strings.Contains(text, "OTHER=1") {
		t.Errorf("other lines lost: %q", text)
	}
	if strings.Contains(text, "old") || !strings.Contains(text, "FLOWARK_DT_READ_TOKEN=new-value") {
		t.Errorf("value not replaced: %q", text)
	}
	got, err := (&Resolver{EnvFile: path}).Resolve("env:FLOWARK_DT_READ_TOKEN")
	if err != nil || got != "new-value" {
		t.Fatalf("resolve = %q, %v", got, err)
	}
}

func TestShouldQuoteEnvValuesThatNeedIt(t *testing.T) {
	path := filepath.Join(t.TempDir(), ".env")
	store := EnvFileStore{Path: path}
	if _, err := store.Put("X", "has space and # hash"); err != nil {
		t.Fatal(err)
	}
	got, err := (&Resolver{EnvFile: path}).Resolve("env:X")
	if err != nil || got != "has space and # hash" {
		t.Fatalf("got %q, %v", got, err)
	}
}

func TestShouldResolveAnEnvReferenceFromTheProcessEnvironment(t *testing.T) {
	t.Setenv("FLOWARK_TEST_SECRET", "from-env")
	got, err := (&Resolver{}).Resolve("env:FLOWARK_TEST_SECRET")
	if err != nil || got != "from-env" {
		t.Fatalf("got %q, %v", got, err)
	}
}

func TestShouldTrimALineEndingLeftOnAnEnvironmentValue(t *testing.T) {
	t.Setenv("FLOWARK_TEST_SECRET", "from-env\r\n")
	v, err := (&Resolver{}).Resolve("env:FLOWARK_TEST_SECRET")
	if err != nil || v != "from-env" {
		t.Fatalf("got %q, %v", v, err)
	}
}

func TestShouldResolveAFileReferenceAndTrimTheNewline(t *testing.T) {
	path := filepath.Join(t.TempDir(), "key")
	_ = os.WriteFile(path, []byte("file-secret\n"), 0o600)
	got, err := (&Resolver{}).Resolve(Ref("file:" + path))
	if err != nil || got != "file-secret" {
		t.Fatalf("got %q, %v", got, err)
	}
}

func TestShouldReportAMissingSecretWithoutPrintingAnything(t *testing.T) {
	keyring.MockInit()
	_, err := (&Resolver{}).Resolve("keychain:flowark/nothing")
	if err == nil || !strings.Contains(err.Error(), "nothing") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldReadAVaultKvV2Secret(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("X-Vault-Token") != "vault-token" || r.URL.Path != "/v1/secret/data/flowark/ai" {
			http.Error(w, "denied", http.StatusForbidden)
			return
		}
		_, _ = w.Write([]byte(`{"data":{"data":{"key":"vault-secret"}}}`))
	}))
	defer srv.Close()
	r := &Resolver{VaultAddr: srv.URL, VaultToken: "vault-token"}
	got, err := r.Resolve("vault:secret/flowark/ai#key")
	if err != nil || got != "vault-secret" {
		t.Fatalf("got %q, %v", got, err)
	}
	if _, err := r.Resolve("vault:secret/flowark/ai#missing"); err == nil {
		t.Error("a missing field must be an error")
	}
	bad := &Resolver{VaultAddr: srv.URL, VaultToken: "wrong"}
	if _, err := bad.Resolve("vault:secret/flowark/ai#key"); err == nil || strings.Contains(err.Error(), "wrong") {
		t.Errorf("a denied read must be an error that does not repeat the token: %v", err)
	}
}

func TestShouldExplainWhenVaultIsNotConfigured(t *testing.T) {
	t.Setenv("VAULT_ADDR", "")
	t.Setenv("VAULT_TOKEN", "")
	_, err := (&Resolver{}).Resolve("vault:secret/x#k")
	if err == nil || !strings.Contains(err.Error(), "VAULT_ADDR") {
		t.Fatalf("err = %v", err)
	}
}
