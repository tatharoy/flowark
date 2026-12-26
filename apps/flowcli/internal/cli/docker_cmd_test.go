package cli

import (
	"strings"
	"testing"
)

func TestShouldSayThereIsNothingToRunBeforeSetup(t *testing.T) {
	h := newHarness(t, nil)
	for _, cmd := range []string{"start", "stop", "status", "logs"} {
		err := h.root(cmd)
		if err == nil || !strings.Contains(err.Error(), "nothing to run yet") {
			t.Errorf("%s: err = %v", cmd, err)
		}
	}
	if h.compose.ups != 0 || h.compose.stops != 0 {
		t.Error("nothing may run before a setup exists")
	}
}

func TestShouldStartFlowarkFromTheSavedSetup(t *testing.T) {
	h := newHarness(t, dockerAnswers())
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	if h.compose.ups != 0 {
		t.Fatal("setup declined the install")
	}
	if err := h.root("start"); err != nil {
		t.Fatal(err)
	}
	if h.compose.ups != 1 || h.compose.waits != 1 || len(h.compose.prepared) != 1 {
		t.Fatalf("compose = %+v", h.compose)
	}
	if h.compose.prepared[0].Values["FLOWARK_SECURITY_SECRET"] == "" {
		t.Error("start reads the secrets again, so a key added later is picked up")
	}
	if !strings.Contains(h.heard(), "Flowark is running: http://localhost:5173") {
		t.Errorf("heard:\n%s", h.heard())
	}
}

func TestShouldPickUpAKeyAddedAfterTheInstallation(t *testing.T) {
	a := dockerAnswers()
	a["ai.enabled"] = true
	a["ai.tools.logs"] = []string{}
	a["ai.tools.monitoring"] = []string{}
	a["ai.tools.traces"] = []string{}
	a["llm.provider"] = "anthropic"
	a["ai.loglevel"] = "off"
	h := newHarness(t, a)
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	if err := h.root("start"); err != nil {
		t.Fatal(err)
	}
	if _, ok := h.compose.prepared[0].Values["ANTHROPIC_API_KEY"]; ok {
		t.Fatal("the key is not stored yet")
	}
	h.p.Answers["secret.value"] = "sk-ant-api03-LATERKEY0000001"
	if err := h.root("secret", "set", "ANTHROPIC_API_KEY"); err != nil {
		t.Fatal(err)
	}
	if err := h.root("start"); err != nil {
		t.Fatal(err)
	}
	if h.compose.prepared[1].Values["ANTHROPIC_API_KEY"] != "sk-ant-api03-LATERKEY0000001" {
		t.Errorf("the second start must carry the key: %v", h.compose.prepared[1].Values)
	}
}

func TestShouldStopAndKeepTheData(t *testing.T) {
	h := newHarness(t, dockerAnswers())
	_ = h.root("setup")
	if err := h.root("stop"); err != nil {
		t.Fatal(err)
	}
	if h.compose.stops != 1 || !strings.Contains(h.out.String(), "data is kept") {
		t.Errorf("stops=%d out=%s", h.compose.stops, h.out)
	}
}

func TestShouldShowStatusAndLogs(t *testing.T) {
	h := newHarness(t, dockerAnswers())
	_ = h.root("setup")
	h.compose.statusText = "NAME   STATUS\napi    running\n"
	h.out.Reset()
	if err := h.root("status"); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(h.out.String(), "api    running") {
		t.Errorf("status: %q", h.out)
	}
	if err := h.root("logs", "agent"); err != nil {
		t.Fatal(err)
	}
	if err := h.root("logs"); err != nil {
		t.Fatal(err)
	}
	if strings.Join(h.compose.logsFor, ",") != "agent," {
		t.Errorf("logs for %v", h.compose.logsFor)
	}
}

func TestShouldOnlyRunTheDockerSetupForNow(t *testing.T) {
	a := dockerAnswers()
	a["target"] = "processes"
	a["database.kind"] = "h2"
	h := newHarness(t, a)
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	if err := h.root("start"); err == nil || !strings.Contains(err.Error(), "nothing to run yet") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldListTheNewCommandsInHelp(t *testing.T) {
	h := newHarness(t, nil)
	if err := h.root("--help"); err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{"start", "stop", "status", "logs"} {
		if !strings.Contains(h.out.String(), want) {
			t.Errorf("help does not list %s", want)
		}
	}
}
