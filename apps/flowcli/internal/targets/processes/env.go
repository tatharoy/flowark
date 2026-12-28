// Package processes runs Flowark on this machine without containers: it builds the API, the web app and the agent from the source
// code and runs them as programs in the background.
package processes

import (
	"fmt"
	"net"
	"net/url"
	"path/filepath"
	"sort"
	"strconv"
	"strings"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
	"gopkg.in/yaml.v3"
)

// Ports are the three ports of an installation.
type Ports struct{ API, Agent, Web int }

// Tools are the programs the build and the run use; an empty dtctl or pup was not set up.
type Tools struct {
	Java, Node, UV string
	Dtctl, Pup     string
}

// Inputs is what a Spec is built from.
type Inputs struct {
	State   *state.State
	Catalog *catalog.Catalog
	Dir     string // ~/.flowark/processes
	Ports   Ports
	// Resolve reads a secret from its reference (the keychain, a private .env, the environment, Vault).
	Resolve func(ref string) (string, error)
}

// Spec is one run of Flowark. The environment maps hold secret values: they are only ever given to the started programs.
type Spec struct {
	AI           bool
	APIEnv       map[string]string
	AgentEnv     map[string]string
	DynatraceURL string // for the dtctl configuration; "" when Dynatrace is not read
	Ports        Ports
	Tools        Tools
	Missing      []string // secrets and variables that cannot be read yet
}

// BuildSpec turns the answers of setup into the environment of each program.
func BuildSpec(in Inputs) (Spec, error) {
	s := in.State
	spec := Spec{AI: s.Bool("ai.enabled"), Ports: in.Ports, APIEnv: map[string]string{}, AgentEnv: map[string]string{}}
	missing := map[string]bool{}
	secret := func(name string) (string, bool) {
		ref, listed := s.Secrets[name]
		if !listed {
			return "", false
		}
		v, err := in.Resolve(ref)
		if err != nil || v == "" {
			missing[name] = true
			return "", false
		}
		return v, true
	}
	// an answer may name an environment variable ("env:NAME") instead of holding the value
	value := func(answer string) string {
		v := s.Str(answer)
		name, isRef := strings.CutPrefix(v, "env:")
		if !isRef {
			return v
		}
		out, err := in.Resolve(v)
		if err != nil || out == "" {
			missing[name] = true
			return ""
		}
		return out
	}

	api := spec.APIEnv
	api["SERVER_ADDRESS"] = "127.0.0.1"
	api["SERVER_PORT"] = strconv.Itoa(in.Ports.API)
	api["SERVER_FORWARD_HEADERS_STRATEGY"] = "framework"
	api["FLOWARK_CORS_ALLOWED_ORIGINS"] = WebOrigin(s.Str("security.cors"), in.Ports.Web)
	api["FLOWARK_SEED_ENABLED"] = strconv.FormatBool(s.Bool("security.seed"))
	if source := s.Str("version.sourcepath"); source != "" {
		api["FLOWARK_DIALECTS_DIR"] = filepath.Join(source, "dialects")
	}
	key, ok := secret("FLOWARK_SECURITY_SECRET")
	if !ok {
		return spec, fmt.Errorf("FLOWARK_SECURITY_SECRET cannot be read, and Flowark must not run with the public default key: add it (flowcli doctor)")
	}
	api["FLOWARK_SECURITY_SECRET"] = key

	typ := s.Str("database.type")
	db, ok := in.Catalog.Database(typ)
	if !ok {
		return spec, fmt.Errorf("unknown database %q: run flowcli setup --restart", typ)
	}
	api["SPRING_PROFILES_ACTIVE"] = db.Profile
	switch typ {
	case "h2":
		// WRITE_DELAY=0: the program is stopped by ending it, so every commit must be on disk already
		api["SPRING_DATASOURCE_URL"] = "jdbc:h2:file:" + filepath.ToSlash(filepath.Join(in.Dir, "data", "flowark")) + ";WRITE_DELAY=0"
	case "sqlite":
		api["FLOWARK_SQLITE_PATH"] = filepath.Join(in.Dir, "data", "flowark.db")
	}
	for _, f := range db.Fields {
		if f.Secret {
			v, ok := secret(f.Env)
			if !ok {
				return spec, fmt.Errorf("%s cannot be read, and the database needs it: add it with flowcli secret set %s", f.Env, f.Env)
			}
			api[f.Env] = v
		} else if v := value("database." + f.ID); v != "" {
			api[f.Env] = v
		}
	}

	if !spec.AI {
		api["FLOWARK_AGENT_URL"] = "" // Ask answers with links
		spec.Missing = names(missing)
		return spec, nil
	}
	connectors, err := connectorEnv()
	if err != nil {
		return spec, err
	}
	for k, v := range connectors {
		api[k] = v
	}
	loopback := func(port int) string { return "http://127.0.0.1:" + strconv.Itoa(port) }
	api["FLOWARK_AGENT_URL"] = loopback(in.Ports.Agent)
	api["FLOWARK_AGENT_CALLBACK_URL"] = loopback(in.Ports.API)

	agent := spec.AgentEnv
	set := func(k, v string) {
		if v != "" {
			agent[k] = v
		}
	}
	for answer := range s.Answers {
		if rest, ok := strings.CutPrefix(answer, "llm."); ok && rest != "provider" {
			set(rest, value(answer))
		}
	}
	if llm, ok := in.Catalog.LLMChoice(s.Str("ai.llm")); ok {
		for _, fixed := range llm.Sets {
			set(fixed.Env, fixed.Value)
		}
	}
	for name := range s.Secrets {
		if name == "FLOWARK_SECURITY_SECRET" || isDatabaseSecret(in.Catalog, name) {
			continue
		}
		v, _ := secret(name)
		set(name, v)
	}
	if url := platformURL(value("ai.FLOWARK_DT_URL")); url != "" {
		set("DT_ENVIRONMENT_URL", url)
		set("FLOWARK_AGENT__DYNATRACE__ENVIRONMENT_URL", url)
		spec.DynatraceURL = url
	}
	set("FLOWARK_AGENT__DATADOG__SITE", value("ai.FLOWARK_DD_SITE"))
	set("FLOWARK_AGENT__SPLUNK__URL", value("ai.FLOWARK_SPLUNK_URL"))
	set("FLOWARK_AGENT__LOGGING__LEVEL", s.Str("ai.loglevel"))
	spec.Missing = names(missing)
	return spec, nil
}

func isDatabaseSecret(cat *catalog.Catalog, name string) bool {
	for _, d := range cat.Databases {
		for _, f := range d.Fields {
			if f.Secret && f.Env == name {
				return true
			}
		}
	}
	return false
}

func names(set map[string]bool) []string {
	var out []string
	for n := range set {
		out = append(out, n)
	}
	sort.Strings(out)
	return out
}

// platformURL is the address dtctl talks to (.apps.), not the classic .live. one the browser shows.
func platformURL(u string) string {
	return strings.TrimRight(strings.Replace(u, ".live.dynatrace.com", ".apps.dynatrace.com", 1), "/")
}

// WebOrigin is the address the person chose with the port the web front really uses.
func WebOrigin(address string, port int) string {
	u, err := url.Parse(address)
	if err != nil || u.Host == "" {
		return "http://localhost:" + strconv.Itoa(port)
	}
	u.Host = net.JoinHostPort(u.Hostname(), strconv.Itoa(port))
	return u.Scheme + "://" + u.Host
}

// connectorEnv is how the API reads each tool, taken from the compose file, so there is one list of it.
func connectorEnv() (map[string]string, error) {
	var file struct {
		Connectors map[string]string `yaml:"x-agent-connectors"`
	}
	if err := yaml.Unmarshal(docker.Compose, &file); err != nil {
		return nil, fmt.Errorf("the embedded compose file is not valid: %w", err)
	}
	out := map[string]string{}
	for k, v := range file.Connectors {
		if strings.HasPrefix(k, "FLOWARK_AGENT_CONNECTORS_") {
			out[k] = v
		}
	}
	return out, nil
}
