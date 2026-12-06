// Package docker runs Flowark with Docker Compose: it turns the answers of setup into the .env file Compose reads, writes the
// compose file, starts the containers and waits until they answer.
package docker

import (
	_ "embed"
	"fmt"
	"net"
	"net/url"
	"sort"
	"strconv"
	"strings"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
)

// Compose is the repository's docker-compose.yml, embedded so a release user needs no checkout. A test keeps it identical to the
// original (copy the file here when it changes).
//
//go:embed docker-compose.yml
var Compose []byte

// ImageTag is the tag of the released images flowcli pulls.
const ImageTag = "latest"

// Inputs is what the .env is built from.
type Inputs struct {
	State   *state.State
	Catalog *catalog.Catalog
	// Resolve reads a secret from its reference (the keychain, a private .env, Vault).
	Resolve func(ref string) (string, error)
}

// Env is the content of the .env file.
type Env struct {
	Values  map[string]string
	Missing []string // secrets that are listed in the setup but not stored yet
}

// BuildEnv turns the answers of setup into the variables docker-compose.yml reads. Secrets are read from where the person keeps
// them, because Compose can only take them from this file: it is private to the user and lives in flowcli's folder, never in a
// repository.
func BuildEnv(in Inputs) (Env, error) {
	s := in.State
	env := Env{Values: map[string]string{}}
	set := func(k, v string) {
		if v != "" {
			env.Values[k] = v
		}
	}

	if s.Str("version.source") != "source" {
		release := in.Catalog.Release
		if registry := s.Str("mirrors.registry"); registry != "" {
			release.ImagesRegistry = strings.TrimRight(registry, "/")
		}
		for _, image := range release.ImageNames() {
			name := image[strings.LastIndex(image, "/")+1:] // flowark-api
			switch name {
			case "flowark-api":
				set("FLOWARK_API_IMAGE", image+":"+ImageTag)
			case "flowark-web":
				set("FLOWARK_WEB_IMAGE", image+":"+ImageTag)
			case "flowark-agent":
				set("FLOWARK_AGENT_IMAGE", image+":"+ImageTag)
			}
		}
	}

	// the company's own sites, each one only when it was given (empty keeps the public one)
	for key, v := range s.Answers {
		if rest, ok := strings.CutPrefix(key, "mirrors."); ok && isEnvName(rest) {
			set(rest, fmt.Sprint(v))
		}
	}

	public := s.Str("security.cors")
	set("FLOWARK_PUBLIC_URL", public)
	if port := localPort(public); port != "" {
		set("FLOWARK_WEB_HOST_PORT", port)
	}
	if s.Bool("security.seed") {
		set("FLOWARK_SEED_ENABLED", "true")
	} else {
		set("FLOWARK_SEED_ENABLED", "false")
	}

	if s.Bool("ai.enabled") {
		for key, v := range s.Answers {
			if rest, ok := strings.CutPrefix(key, "ai."); ok && isEnvName(rest) {
				set(rest, fmt.Sprint(v))
			}
			if rest, ok := strings.CutPrefix(key, "llm."); ok && isEnvName(rest) {
				set(rest, fmt.Sprint(v))
			}
		}
		if llm, ok := in.Catalog.LLMChoice(s.Str("ai.llm")); ok {
			for _, set1 := range llm.Sets {
				set(set1.Env, set1.Value)
			}
		}
		set("FLOWARK_AGENT_LOG_LEVEL", s.Str("ai.loglevel"))
	}

	names := make([]string, 0, len(s.Secrets))
	for n := range s.Secrets {
		names = append(names, n)
	}
	sort.Strings(names)
	for _, n := range names {
		v, err := in.Resolve(s.Secrets[n])
		if err != nil || v == "" {
			env.Missing = append(env.Missing, n)
			continue
		}
		env.Values[n] = v
	}
	return env, nil
}

func isEnvName(s string) bool {
	if s == "" {
		return false
	}
	for _, r := range s {
		if !(r == '_' || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9')) {
			return false
		}
	}
	return true
}

// localPort is the port of an address on this machine ("http://localhost:5173" gives "5173"), else "".
func localPort(address string) string {
	u, err := url.Parse(address)
	if err != nil || u.Host == "" {
		return ""
	}
	host := u.Hostname()
	if host != "localhost" && host != "127.0.0.1" && host != "::1" {
		return ""
	}
	return u.Port()
}

// Line writes one NAME=value line Compose reads literally: single quotes keep a $ from being treated as a variable.
func Line(name, value string) (string, error) {
	switch {
	case strings.ContainsAny(value, "\r\n"):
		return "", fmt.Errorf("%s has a line break, which a .env file cannot hold", name)
	case !strings.ContainsAny(value, " #\"'$\\`"):
		return name + "=" + value, nil
	case !strings.Contains(value, "'"):
		return name + "='" + value + "'", nil
	case !strings.ContainsAny(value, "$`"):
		// double quotes allow a single quote; only a backslash and a double quote need an escape
		return name + `="` + strings.NewReplacer(`\`, `\\`, `"`, `\"`).Replace(value) + `"`, nil
	}
	return "", fmt.Errorf("%s contains a single quote and a $ or backtick, which a .env file cannot hold safely: use a value without them", name)
}

// File renders the values as the content of a .env file, sorted so the file is the same each time.
func (e Env) File() (string, error) {
	keys := make([]string, 0, len(e.Values))
	for k := range e.Values {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	var b strings.Builder
	b.WriteString("# Written by flowcli from your setup. It holds secrets: keep it private and out of any repository.\n")
	for _, k := range keys {
		line, err := Line(k, e.Values[k])
		if err != nil {
			return "", err
		}
		b.WriteString(line + "\n")
	}
	return b.String(), nil
}

// Port reads a port from the values, or the default when it is not set.
func (e Env) Port(name string, def int) int {
	if v, ok := e.Values[name]; ok {
		if n, err := strconv.Atoi(v); err == nil && n > 0 {
			return n
		}
	}
	return def
}

// PortFree reports whether a TCP port on this machine can be bound.
func PortFree(port int) bool {
	l, err := net.Listen("tcp", ":"+strconv.Itoa(port))
	if err != nil {
		return false
	}
	_ = l.Close()
	return true
}
