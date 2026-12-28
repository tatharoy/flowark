package processes

import (
	"errors"
	"path/filepath"
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
)

func spec(t *testing.T, answers map[string]any, secretRefs map[string]string, values map[string]string) (Spec, error) {
	t.Helper()
	cat, err := catalog.Load()
	if err != nil {
		t.Fatal(err)
	}
	s, err := state.Load(filepath.Join(t.TempDir(), "state.yaml"))
	if err != nil {
		t.Fatal(err)
	}
	for k, v := range answers {
		s.Set(k, v)
	}
	s.Secrets = secretRefs
	return BuildSpec(Inputs{
		State: s, Catalog: cat, Dir: "/home/u/.flowark/processes", Ports: Ports{API: 8081, Agent: 8090, Web: 5174},
		Resolve: func(ref string) (string, error) {
			if v, ok := values[ref]; ok {
				return v, nil
			}
			return "", errors.New("not set")
		},
	})
}

var securityRef = map[string]string{"FLOWARK_SECURITY_SECRET": "env:FLOWARK_SECURITY_SECRET"}
var securityValue = map[string]string{"env:FLOWARK_SECURITY_SECRET": "k3y"}

func TestShouldSetEachDatabase(t *testing.T) {
	cases := []struct {
		db      string
		answers map[string]any
		refs    map[string]string
		want    map[string]string
	}{
		{"h2", nil, nil, map[string]string{"SPRING_PROFILES_ACTIVE": "h2-file", "SPRING_DATASOURCE_URL": "jdbc:h2:file:/home/u/.flowark/processes/data/flowark;WRITE_DELAY=0"}},
		{"sqlite", nil, nil, map[string]string{"SPRING_PROFILES_ACTIVE": "sqlite", "FLOWARK_SQLITE_PATH": filepath.Join("/home/u/.flowark/processes", "data", "flowark.db")}},
		{"postgres", map[string]any{"database.host": "db.example.com", "database.port": "5433", "database.name": "fa", "database.user": "app"},
			map[string]string{"FLOWARK_PG_PASSWORD": "env:PW"},
			map[string]string{"SPRING_PROFILES_ACTIVE": "postgres", "FLOWARK_PG_HOST": "db.example.com", "FLOWARK_PG_PORT": "5433", "FLOWARK_PG_DB": "fa", "FLOWARK_PG_USER": "app", "FLOWARK_PG_PASSWORD": "pw"}},
	}
	for _, c := range cases {
		t.Run(c.db, func(t *testing.T) {
			a := map[string]any{"database.type": c.db, "security.cors": "http://localhost:5173", "security.seed": true}
			for k, v := range c.answers {
				a[k] = v
			}
			refs := map[string]string{"FLOWARK_SECURITY_SECRET": "env:FLOWARK_SECURITY_SECRET"}
			for k, v := range c.refs {
				refs[k] = v
			}
			s, err := spec(t, a, refs, map[string]string{"env:FLOWARK_SECURITY_SECRET": "k3y", "env:PW": "pw"})
			if err != nil {
				t.Fatal(err)
			}
			for k, v := range c.want {
				if s.APIEnv[k] != v {
					t.Errorf("%s = %q, want %q", k, s.APIEnv[k], v)
				}
			}
		})
	}
}

func TestShouldBindTheApiToTheLoopbackAndAllowTheMovedWebPort(t *testing.T) {
	s, err := spec(t, map[string]any{"database.type": "h2", "security.cors": "http://localhost:5173", "security.seed": false,
		"version.sourcepath": "/src"}, securityRef, securityValue)
	if err != nil {
		t.Fatal(err)
	}
	for k, v := range map[string]string{
		"SERVER_ADDRESS": "127.0.0.1", "SERVER_PORT": "8081", "SERVER_FORWARD_HEADERS_STRATEGY": "framework",
		"FLOWARK_SECURITY_SECRET": "k3y", "FLOWARK_SEED_ENABLED": "false", "FLOWARK_CORS_ALLOWED_ORIGINS": "http://localhost:5174",
		"FLOWARK_DIALECTS_DIR": filepath.Join("/src", "dialects"), "FLOWARK_AGENT_URL": "",
	} {
		if s.APIEnv[k] != v {
			t.Errorf("%s = %q, want %q", k, s.APIEnv[k], v)
		}
	}
	if s.AI || len(s.AgentEnv) != 0 {
		t.Error("no agent without AI Assist")
	}
}

func TestShouldGiveTheAgentItsKeysAndTheApiOnlyReferences(t *testing.T) {
	s, err := spec(t, map[string]any{
		"database.type": "h2", "security.cors": "http://localhost:5173",
		"ai.enabled": true, "ai.llm": "anthropic", "ai.loglevel": "metadata", "ai.tools": []string{"dynatrace"},
		"ai.FLOWARK_DT_URL": "env:FLOWARK_DT_URL",
	}, map[string]string{
		"FLOWARK_SECURITY_SECRET": "env:FLOWARK_SECURITY_SECRET",
		"ANTHROPIC_API_KEY":       "env:ANTHROPIC_API_KEY",
		"FLOWARK_DT_READ_TOKEN":   "env:FLOWARK_DT_READ_TOKEN",
	}, map[string]string{
		"env:FLOWARK_SECURITY_SECRET": "k3y", "env:ANTHROPIC_API_KEY": "ai-key", "env:FLOWARK_DT_READ_TOKEN": "dt-token",
		"env:FLOWARK_DT_URL": "https://abc.live.dynatrace.com",
	})
	if err != nil {
		t.Fatal(err)
	}
	for k, v := range map[string]string{
		"ANTHROPIC_API_KEY": "ai-key", "FLOWARK_AGENT__LLM__KEY_REF": "env:ANTHROPIC_API_KEY", "FLOWARK_DT_READ_TOKEN": "dt-token",
		"DT_ENVIRONMENT_URL": "https://abc.apps.dynatrace.com", "FLOWARK_AGENT__DYNATRACE__ENVIRONMENT_URL": "https://abc.apps.dynatrace.com",
		"FLOWARK_AGENT__LOGGING__LEVEL": "metadata",
	} {
		if s.AgentEnv[k] != v {
			t.Errorf("agent %s = %q, want %q", k, s.AgentEnv[k], v)
		}
	}
	if s.DynatraceURL != "https://abc.apps.dynatrace.com" {
		t.Errorf("dtctl gets the platform address: %q", s.DynatraceURL)
	}
	for k, v := range map[string]string{
		"FLOWARK_AGENT_URL": "http://127.0.0.1:8090", "FLOWARK_AGENT_CALLBACK_URL": "http://127.0.0.1:8081",
		"FLOWARK_AGENT_CONNECTORS_0_TOOL": "Dynatrace Logs", "FLOWARK_AGENT_CONNECTORS_0_SECRET_REF": "env:FLOWARK_DT_READ_TOKEN",
		"FLOWARK_AGENT_CONNECTORS_4_TOOL": "Splunk",
	} {
		if s.APIEnv[k] != v {
			t.Errorf("api %s = %q, want %q", k, s.APIEnv[k], v)
		}
	}
	for k, v := range s.APIEnv {
		if v == "ai-key" || v == "dt-token" {
			t.Errorf("the API does not need the value of %s", k)
		}
	}
}

func TestShouldReportWhatIsMissingAndRefuseToRunWithoutItsKeys(t *testing.T) {
	a := map[string]any{"database.type": "h2", "security.cors": "http://localhost:5173", "ai.enabled": true, "ai.llm": "anthropic", "ai.FLOWARK_DT_URL": "env:NOPE"}
	refs := map[string]string{"FLOWARK_SECURITY_SECRET": "env:FLOWARK_SECURITY_SECRET", "ANTHROPIC_API_KEY": "env:ANTHROPIC_API_KEY"}
	s, err := spec(t, a, refs, securityValue)
	if err != nil {
		t.Fatal(err)
	}
	if got := strings.Join(s.Missing, ","); got != "ANTHROPIC_API_KEY,NOPE" {
		t.Errorf("missing = %s", got)
	}
	if _, err := spec(t, a, refs, nil); err == nil || !strings.Contains(err.Error(), "FLOWARK_SECURITY_SECRET") {
		t.Errorf("without the security key the API would fall back to a public default: %v", err)
	}
	b := map[string]any{"database.type": "postgres", "security.cors": "http://localhost:5173"}
	if _, err := spec(t, b, map[string]string{"FLOWARK_SECURITY_SECRET": "env:FLOWARK_SECURITY_SECRET", "FLOWARK_PG_PASSWORD": "env:PW"}, securityValue); err == nil || !strings.Contains(err.Error(), "FLOWARK_PG_PASSWORD") {
		t.Errorf("err = %v", err)
	}
}
