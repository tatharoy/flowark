package catalog

import (
	"strings"
	"testing"
)

func TestShouldLoadTheEmbeddedCatalog(t *testing.T) {
	c, err := Load()
	if err != nil {
		t.Fatal(err)
	}
	if c.Version != 1 || len(c.Targets) == 0 || len(c.Tools) == 0 || len(c.LLM) == 0 {
		t.Fatalf("catalog looks empty: %+v", c)
	}
}

func TestShouldOnlyOfferTargetsThatAreBuiltAsAvailable(t *testing.T) {
	c, _ := Load()
	var available []string
	for _, tg := range c.Targets {
		if tg.Available {
			available = append(available, tg.ID)
		}
		if tg.Name == "" || tg.Help == "" {
			t.Errorf("target %q needs a name and a help text", tg.ID)
		}
	}
	if strings.Join(available, ",") != "processes,docker,minikube" {
		t.Fatalf("available targets = %v", available)
	}
}

func TestShouldGroupTargetsByPlace(t *testing.T) {
	c, _ := Load()
	ids := func(ts []Target) string {
		var out []string
		for _, tg := range ts {
			out = append(out, tg.ID)
		}
		return strings.Join(out, ",")
	}
	if got := ids(c.TargetsIn("local")); got != "processes,docker,minikube" {
		t.Errorf("local = %s", got)
	}
	if got := ids(c.TargetsIn("cloud")); got != "server,aks,eks,gke,kubernetes,ecs" {
		t.Errorf("cloud = %s", got)
	}
	if len(c.Places) != 2 {
		t.Errorf("places = %v", c.Places)
	}
}

func TestShouldNameWhereTheReleaseComesFrom(t *testing.T) {
	c, _ := Load()
	if !strings.HasPrefix(c.Release.AssetsURL, "https://github.com/") {
		t.Errorf("assets url = %q", c.Release.AssetsURL)
	}
	names := c.Release.ImageNames()
	if len(names) != 3 || names[0] != "ghcr.io/tatharoy/flowark-api" {
		t.Errorf("images = %v", names)
	}
}

func TestShouldTellWhereToGetAnAccessKeyForEveryAiService(t *testing.T) {
	c, _ := Load()
	for _, l := range c.LLM {
		if l.KeyHelp.Text == "" {
			t.Errorf("%s needs a line on how to get access", l.ID)
		}
		if l.ID != "gateway" && (!strings.HasPrefix(l.KeyHelp.Page, "https://") || !strings.HasPrefix(l.KeyHelp.Docs, "https://")) {
			t.Errorf("%s needs the page to create a key and the official guide: %+v", l.ID, l.KeyHelp)
		}
	}
}

func TestShouldSayWhichToolsAiAssistReads(t *testing.T) {
	c, _ := Load()
	want := map[string]string{"dynatrace": "full", "datadog": "full", "splunk": "experimental", "grafana": "none", "elastic": "none"}
	for id, ai := range want {
		tool, ok := c.Tool(id)
		if !ok || tool.AI != ai {
			t.Errorf("tool %q: %+v (want ai=%s)", id, tool, ai)
		}
	}
}

func TestShouldGiveEveryAiToolItsCredentialGuide(t *testing.T) {
	c, _ := Load()
	for _, tool := range c.Tools {
		if tool.AI == "none" {
			if len(tool.Settings) > 0 || len(tool.Guide.Steps) > 0 {
				t.Errorf("%s: a links-only tool needs no credentials", tool.ID)
			}
			continue
		}
		if len(tool.Guide.Steps) == 0 || len(tool.Guide.Scopes) == 0 || len(tool.Settings) == 0 {
			t.Errorf("%s: an AI tool needs a guide, scopes and settings", tool.ID)
		}
		hasSecret := false
		for _, s := range tool.Settings {
			hasSecret = hasSecret || s.Secret
		}
		if !hasSecret {
			t.Errorf("%s: no setting is marked secret", tool.ID)
		}
	}
}

func TestShouldMarkEveryPasswordAndKeyAsSecret(t *testing.T) {
	c, _ := Load()
	for _, db := range c.Databases {
		for _, f := range db.Fields {
			isPassword := f.ID == "password"
			if isPassword != f.Secret {
				t.Errorf("%s.%s: secret = %v", db.ID, f.ID, f.Secret)
			}
		}
	}
	for _, tool := range c.Tools {
		for _, s := range tool.Settings {
			if (strings.Contains(s.Env, "TOKEN") || strings.Contains(s.Env, "KEY")) && !s.Secret {
				t.Errorf("%s: %s must be secret", tool.ID, s.Env)
			}
		}
	}
	for _, l := range c.LLM {
		for _, f := range l.Fields {
			if strings.HasSuffix(f.Env, "KEY") && !f.Secret {
				t.Errorf("%s: %s must be secret", l.ID, f.Env)
			}
		}
	}
}

func TestShouldKeepEnvironmentNamesUniqueWithinOneChoice(t *testing.T) {
	c, _ := Load()
	for _, tool := range c.Tools {
		seen := map[string]bool{}
		for _, s := range tool.Settings {
			if seen[s.Env] {
				t.Errorf("%s repeats %s", tool.ID, s.Env)
			}
			seen[s.Env] = true
		}
	}
}

func TestShouldListEveryEnvironmentNameTheCatalogUses(t *testing.T) {
	c, _ := Load()
	names := c.EnvNames()
	for _, want := range []string{"FLOWARK_DT_READ_TOKEN", "FLOWARK_PG_PASSWORD", "ANTHROPIC_API_KEY", "FLOWARK_SECURITY_SECRET", "FLOWARK_AGENT__LLM__KEY_REF"} {
		if !names.Has(want) {
			t.Errorf("missing %s", want)
		}
	}
	if names.Has("FLOWARK_AGENT_GATEWAY_KEY") {
		t.Error("a name flowcli chooses itself is not checked against the code and must be reported separately")
	}
	if !c.FreeNames().Has("FLOWARK_AGENT_GATEWAY_KEY") {
		t.Error("the gateway key holder is a free name")
	}
}

func TestShouldFindTheSettingsOfAnLlmChoice(t *testing.T) {
	c, _ := Load()
	llm, ok := c.LLMChoice("gateway")
	if !ok || !llm.Available || len(llm.Fields) != 2 {
		t.Fatalf("%+v", llm)
	}
	if o, _ := c.LLMChoice("openai"); o.Available {
		t.Error("OpenAI is not available until the agent supports it")
	}
}

func TestShouldAskAboutLogsMonitoringAndTracesSeparately(t *testing.T) {
	c, _ := Load()
	var ids []string
	for _, s := range c.Signals {
		ids = append(ids, s.ID)
		if s.Title == "" || s.Name == "" || len(c.ToolsFor(s.ID)) == 0 {
			t.Errorf("signal %q needs a title, a name and at least one tool: %+v", s.ID, s)
		}
	}
	if strings.Join(ids, ",") != "logs,apm" {
		t.Fatalf("signals = %v", ids)
	}
}

func TestShouldOnlyOfferToolsFlowarkHasLinksFor(t *testing.T) {
	c, _ := Load()
	if _, ok := c.Tool("newrelic"); ok {
		t.Error("New Relic has no dialect, so it must not be offered")
	}
	for _, id := range []string{"splunk", "datadog", "dynatrace", "elastic", "grafana", "cloudwatch", "jaeger"} {
		if _, ok := c.Tool(id); !ok {
			t.Errorf("%s should be offered", id)
		}
	}
}

func TestShouldReadOnlySignalsAToolIsOfferedFor(t *testing.T) {
	c, _ := Load()
	for _, tool := range c.Tools {
		for _, sig := range tool.AISignals {
			offered := false
			for _, o := range tool.Offers {
				offered = offered || o == sig
			}
			if !offered {
				t.Errorf("%s: AI Assist reads %q but it is not offered for it", tool.ID, sig)
			}
		}
		if tool.AI == "none" && len(tool.AISignals) > 0 {
			t.Errorf("%s: a links-only tool reads nothing", tool.ID)
		}
		if tool.AI != "none" && len(tool.AISignals) == 0 {
			t.Errorf("%s: an AI tool reads at least one kind", tool.ID)
		}
	}
	splunk, _ := c.Tool("splunk")
	if splunk.ReadsSignal("traces") || !splunk.ReadsSignal("logs") {
		t.Error("Splunk is read for logs, and has no traces signal of its own")
	}
}

func TestShouldNameAToolForWhatItDoesInEachKind(t *testing.T) {
	c, _ := Load()
	g, _ := c.Tool("grafana")
	if g.LabelFor("logs") != "Grafana Loki" || g.LabelFor("apm") != "Grafana dashboards, Prometheus and Tempo" {
		t.Errorf("labels: %q %q", g.LabelFor("logs"), g.LabelFor("apm"))
	}
	d, _ := c.Tool("dynatrace")
	if d.LabelFor("logs") != "Dynatrace" {
		t.Errorf("a tool with one name keeps it: %q", d.LabelFor("logs"))
	}
}
