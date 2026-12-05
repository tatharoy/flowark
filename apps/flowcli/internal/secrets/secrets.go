// Package secrets keeps secret values out of flowcli's own files. Everything flowcli writes holds only references
// ("keychain:flowark/NAME", "env:NAME", "file:/path", "vault:mount/path#key"); the value lives in the OS keychain, in a
// private .env file or in Vault, and is read again only when a process is started.
package secrets

import (
	"fmt"
	"regexp"
	"strings"
)

// Scheme is the part of a reference before the first colon.
type Scheme string

const (
	Keychain Scheme = "keychain"
	Env      Scheme = "env"
	File     Scheme = "file"
	Vault    Scheme = "vault"
)

// ServiceName is the keychain service every flowcli secret is stored under.
const ServiceName = "flowark"

// Ref is a reference to a secret, never the secret itself.
type Ref string

// Parse splits a reference into its scheme and the rest.
func Parse(r string) (Scheme, string, error) {
	scheme, rest, ok := strings.Cut(r, ":")
	if !ok || rest == "" {
		return "", "", fmt.Errorf("%q is not a secret reference: use keychain:flowark/NAME, env:NAME, file:/path or vault:mount/path#key", r)
	}
	switch Scheme(scheme) {
	case Keychain, Env, File, Vault:
		return Scheme(scheme), rest, nil
	}
	return "", "", fmt.Errorf("%q is not a known kind of secret reference", scheme)
}

var tokenShapes = []*regexp.Regexp{
	regexp.MustCompile(`^dt0[a-z]\d{2}\.`),                             // Dynatrace tokens
	regexp.MustCompile(`^sk-[A-Za-z0-9_-]{8,}`),                        // OpenAI and Anthropic keys
	regexp.MustCompile(`^AIza[0-9A-Za-z_-]{20,}`),                      // Google API keys
	regexp.MustCompile(`^(ghp|gho|ghs|github_pat)_`),                   // GitHub tokens
	regexp.MustCompile(`^eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.`), // JWTs (Splunk tokens)
	regexp.MustCompile(`^[0-9a-f]{32,}$`),                              // long hex keys (Datadog)
}

// LooksLikeSecret reports whether a value has the shape of a token or key, so it can be refused where only a reference
// belongs.
func LooksLikeSecret(v string) bool {
	for _, re := range tokenShapes {
		if re.MatchString(v) {
			return true
		}
	}
	return false
}

// Redact replaces every occurrence of the given secret values in text.
func Redact(text string, values ...string) string {
	for _, v := range values {
		if len(v) >= 4 {
			text = strings.ReplaceAll(text, v, "***")
		}
	}
	return text
}
