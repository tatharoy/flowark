package secrets

import (
	"bufio"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/zalando/go-keyring"
)

// KeychainStore keeps secrets in the OS keychain: Windows Credential Manager, macOS Keychain or the Secret Service.
type KeychainStore struct{}

// Put stores a value and returns the reference to save instead of it.
func (KeychainStore) Put(name, value string) (Ref, error) {
	if err := keyring.Set(ServiceName, name, value); err != nil {
		return "", fmt.Errorf("the OS keychain refused %q: %w", name, err)
	}
	return Ref("keychain:" + ServiceName + "/" + name), nil
}

// EnvFileStore keeps secrets in a private .env file, which Docker Compose reads.
type EnvFileStore struct{ Path string }

// Put writes NAME=value, replacing an earlier NAME line and keeping every other line.
func (s EnvFileStore) Put(name, value string) (Ref, error) {
	var lines []string
	if f, err := os.Open(s.Path); err == nil {
		sc := bufio.NewScanner(f)
		for sc.Scan() {
			lines = append(lines, sc.Text())
		}
		_ = f.Close()
	}
	entry := name + "=" + quoteEnv(value)
	replaced := false
	for i, l := range lines {
		if strings.HasPrefix(l, name+"=") {
			lines[i], replaced = entry, true
		}
	}
	if !replaced {
		lines = append(lines, entry)
	}
	if err := os.MkdirAll(filepath.Dir(s.Path), 0o700); err != nil {
		return "", err
	}
	tmp := s.Path + ".tmp"
	if err := os.WriteFile(tmp, []byte(strings.Join(lines, "\n")+"\n"), 0o600); err != nil {
		return "", err
	}
	if err := os.Rename(tmp, s.Path); err != nil {
		return "", err
	}
	return Ref("env:" + name), nil
}

func quoteEnv(v string) string {
	if strings.ContainsAny(v, " #\"'\\$`") {
		return `"` + strings.NewReplacer(`\`, `\\`, `"`, `\"`).Replace(v) + `"`
	}
	return v
}

func unquoteEnv(v string) string {
	if len(v) >= 2 && v[0] == '"' && v[len(v)-1] == '"' {
		return strings.NewReplacer(`\"`, `"`, `\\`, `\`).Replace(v[1 : len(v)-1])
	}
	return v
}

// Remove deletes the stored value a reference points to: a keychain entry, or a line of the private .env. A secret in a file or in
// Vault is not flowcli's to delete, so nothing happens and false is returned.
func Remove(ref Ref, envFile string) (bool, error) {
	scheme, rest, err := Parse(string(ref))
	if err != nil {
		return false, err
	}
	switch scheme {
	case Keychain:
		name := strings.TrimPrefix(rest, ServiceName+"/")
		if err := keyring.Delete(ServiceName, name); err != nil && err != keyring.ErrNotFound {
			return false, err
		}
		return true, nil
	case Env:
		if envFile == "" {
			return false, nil
		}
		data, err := os.ReadFile(envFile)
		if err != nil {
			return false, nil
		}
		var kept []string
		for _, line := range strings.Split(strings.TrimRight(string(data), "\n"), "\n") {
			if !strings.HasPrefix(line, rest+"=") {
				kept = append(kept, line)
			}
		}
		return true, os.WriteFile(envFile, []byte(strings.Join(kept, "\n")+"\n"), 0o600)
	}
	return false, nil
}

// Resolver turns a reference into the value, at the moment a process is started.
type Resolver struct {
	EnvFile    string // a .env file to look in for env: references, before the process environment
	VaultAddr  string // defaults to $VAULT_ADDR
	VaultToken string // defaults to $VAULT_TOKEN
	HTTP       *http.Client
}

// Resolve reads the secret a reference points to. Errors name the reference, never the value.
func (r *Resolver) Resolve(ref Ref) (string, error) {
	scheme, rest, err := Parse(string(ref))
	if err != nil {
		return "", err
	}
	switch scheme {
	case Keychain:
		name := strings.TrimPrefix(rest, ServiceName+"/")
		v, err := keyring.Get(ServiceName, name)
		if err != nil {
			return "", fmt.Errorf("no keychain entry %q: %w", name, err)
		}
		return v, nil
	case Env:
		if r.EnvFile != "" {
			if v, ok := readEnvFile(r.EnvFile, rest); ok {
				return v, nil
			}
		}
		if v, ok := os.LookupEnv(rest); ok {
			return strings.TrimRight(v, "\r\n"), nil
		}
		return "", fmt.Errorf("environment variable %s is not set", rest)
	case File:
		data, err := os.ReadFile(rest)
		if err != nil {
			return "", fmt.Errorf("cannot read %s: %w", rest, err)
		}
		return strings.TrimRight(string(data), "\r\n"), nil
	case Vault:
		return r.vault(rest)
	}
	return "", fmt.Errorf("unsupported reference %q", ref)
}

func readEnvFile(path, name string) (string, bool) {
	f, err := os.Open(path)
	if err != nil {
		return "", false
	}
	defer f.Close()
	sc := bufio.NewScanner(f)
	for sc.Scan() {
		if v, ok := strings.CutPrefix(sc.Text(), name+"="); ok {
			return unquoteEnv(v), true
		}
	}
	return "", false
}

// vault reads a KV version 2 secret: "mount/path#field" is GET /v1/mount/data/path.
func (r *Resolver) vault(rest string) (string, error) {
	addr, token := r.VaultAddr, r.VaultToken
	if addr == "" {
		addr = os.Getenv("VAULT_ADDR")
	}
	if token == "" {
		token = os.Getenv("VAULT_TOKEN")
	}
	if addr == "" || token == "" {
		return "", fmt.Errorf("reading from Vault needs VAULT_ADDR and VAULT_TOKEN in the environment")
	}
	path, field, ok := strings.Cut(rest, "#")
	mount, sub, ok2 := strings.Cut(path, "/")
	if !ok || !ok2 || field == "" || sub == "" {
		return "", fmt.Errorf("a Vault reference looks like vault:mount/path#field, got vault:%s", rest)
	}
	client := r.HTTP
	if client == nil {
		client = &http.Client{Timeout: 10 * time.Second}
	}
	req, err := http.NewRequest(http.MethodGet, strings.TrimRight(addr, "/")+"/v1/"+mount+"/data/"+sub, nil)
	if err != nil {
		return "", err
	}
	req.Header.Set("X-Vault-Token", token)
	resp, err := client.Do(req)
	if err != nil {
		return "", fmt.Errorf("cannot reach Vault at %s: %w", addr, err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("Vault answered %d for %s/%s", resp.StatusCode, mount, sub)
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return "", err
	}
	var parsed struct {
		Data struct {
			Data map[string]any `json:"data"`
		} `json:"data"`
	}
	if err := json.Unmarshal(body, &parsed); err != nil {
		return "", fmt.Errorf("Vault answered something that is not a KV v2 secret: %w", err)
	}
	if v, ok := parsed.Data.Data[field].(string); ok {
		return v, nil
	}
	return "", fmt.Errorf("the Vault secret %s/%s has no field %q", mount, sub, field)
}
