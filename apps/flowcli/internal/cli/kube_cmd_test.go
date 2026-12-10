package cli

import (
	"strings"
	"testing"
)

func minikubeAnswers() map[string]any {
	a := dockerAnswers()
	a["target"] = "minikube"
	return a
}

func TestShouldStartStopAndShowStatusAndLogsForMinikube(t *testing.T) {
	h := newHarness(t, minikubeAnswers())
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	if h.kube.ups != 0 {
		t.Fatal("the install was declined")
	}
	if err := h.root("start"); err != nil {
		t.Fatal(err)
	}
	if h.kube.ups != 1 || h.compose.ups != 0 {
		t.Errorf("start goes to minikube, not Docker: kube=%d compose=%d", h.kube.ups, h.compose.ups)
	}
	if err := h.root("stop"); err != nil {
		t.Fatal(err)
	}
	if h.kube.stops != 1 || h.compose.stops != 0 {
		t.Errorf("stop: kube=%d compose=%d", h.kube.stops, h.compose.stops)
	}
	h.kube.status = "NAME  READY\nflowark-api  1/1\n"
	h.out.Reset()
	if err := h.root("status"); err != nil || !strings.Contains(h.out.String(), "flowark-api  1/1") {
		t.Errorf("status: %v %q", err, h.out)
	}
	if err := h.root("logs", "api"); err != nil {
		t.Fatal(err)
	}
	if strings.Join(h.kube.logsFor, ",") != "api" {
		t.Errorf("logs for %v", h.kube.logsFor)
	}
}

func TestShouldUseTheSourceFolderForMinikubeToo(t *testing.T) {
	a := minikubeAnswers()
	a["version"] = "source"
	a["version.sourcepath"] = "/work/flowark"
	h := newHarness(t, a)
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	if err := h.root("start"); err != nil {
		t.Fatal(err)
	}
	if !strings.HasSuffix(strings.ReplaceAll(h.kube.source, "\\", "/"), "/work/flowark") {
		t.Errorf("source = %q", h.kube.source)
	}
}
