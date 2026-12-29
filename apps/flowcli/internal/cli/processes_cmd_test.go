package cli

import (
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/processes"
)

type fakeLocal struct {
	builds, ups, stops int
	logsFor            []string
	source             string
	release            string
}

func (f *fakeLocal) SetSource(d string)     { f.source = d }
func (f *fakeLocal) UseRelease(v, _ string) { f.release = v }
func (f *fakeLocal) LatestRelease(string) (string, error) {
	return "0.0.9", nil
}
func (f *fakeLocal) Fetch(bool) error            { return nil }
func (f *fakeLocal) SavedPorts() processes.Ports { return processes.Ports{} }
func (f *fakeLocal) FreePorts(w processes.Ports) (processes.Ports, error) {
	return w, nil
}
func (f *fakeLocal) Built(bool) bool                    { return f.builds > 0 }
func (f *fakeLocal) Build(processes.Spec) error         { f.builds++; return nil }
func (f *fakeLocal) Up(processes.Spec) error            { f.ups++; return nil }
func (f *fakeLocal) Stop() error                        { f.stops++; return nil }
func (f *fakeLocal) Status() (string, error)            { return "api    running\n", nil }
func (f *fakeLocal) Logs(s string) error                { f.logsFor = append(f.logsFor, s); return nil }
func (f *fakeLocal) WebURL() string                     { return "http://localhost:5173" }
func (f *fakeLocal) Directory() string                  { return "/x/processes" }
func (f *fakeLocal) Existing() (docker.Existing, error) { return docker.Existing{}, nil }
func (f *fakeLocal) Remove(bool) error                  { return nil }

func TestShouldStartStopAndShowTheProgramsOfFlowark(t *testing.T) {
	a := dockerAnswers()
	a["target"], a["database.kind"] = "processes", "h2"
	a["version"], a["version.sourcepath"] = "source", "/work/flowark"
	h := newHarness(t, a)
	local := &fakeLocal{}
	envFile := h.dir + "/flowark.env"
	root := func(args ...string) error {
		cmd := NewRoot(Deps{
			Out: h.out, StatePath: h.state, Version: "9",
			Prompter: func() prompt.Prompter { return h.p },
			Env: func() steps.Env {
				return steps.Env{GOOS: "linux", Tools: okTools{}, EnvFile: secrets.EnvFileStore{Path: envFile},
					Resolver: &secrets.Resolver{EnvFile: envFile}, Local: local}
			},
		})
		cmd.SetArgs(args)
		return cmd.Execute()
	}
	for _, args := range [][]string{{"setup"}, {"start"}, {"start"}, {"start", "--build"}, {"status"}, {"logs", "agent"}, {"stop"}} {
		if err := root(args...); err != nil {
			t.Fatalf("%v: %v", args, err)
		}
	}
	if local.builds != 2 || local.ups != 3 || local.stops != 4 {
		t.Errorf("builds %d ups %d stops %d", local.builds, local.ups, local.stops)
	}
	if strings.Join(local.logsFor, ",") != "agent" || !strings.Contains(h.out.String(), "api    running") || local.source == "" {
		t.Errorf("%v %q", local.logsFor, local.source)
	}
}

func TestShouldMoveToAnotherReleaseWithStartVersion(t *testing.T) {
	a := dockerAnswers()
	a["target"], a["database.kind"] = "processes", "h2"
	a["version"], a["version.release"] = "release", "0.0.1"
	h := newHarness(t, a)
	local := &fakeLocal{}
	envFile := h.dir + "/flowark.env"
	root := func(args ...string) error {
		cmd := NewRoot(Deps{
			Out: h.out, StatePath: h.state, Version: "0.0.1",
			Prompter: func() prompt.Prompter { return h.p },
			Env: func() steps.Env {
				return steps.Env{GOOS: "linux", Tools: okTools{}, EnvFile: secrets.EnvFileStore{Path: envFile},
					Resolver: &secrets.Resolver{EnvFile: envFile}, Local: local}
			},
		})
		cmd.SetArgs(args)
		return cmd.Execute()
	}
	for _, args := range [][]string{{"setup"}, {"start", "--version", "v0.0.2"}, {"start"}} {
		if err := root(args...); err != nil {
			t.Fatalf("%v: %v", args, err)
		}
	}
	if local.release != "0.0.2" {
		t.Errorf("the new version is kept: %s", local.release)
	}
	if err := root("start", "--version", "latest"); err != nil || local.release != "0.0.9" {
		t.Errorf("%v %s", err, local.release)
	}
	if err := root("start", "--version", "../x"); err == nil {
		t.Error("not a version")
	}
}

func TestShouldRefuseToBuildForTheContainerWays(t *testing.T) {
	h := newHarness(t, dockerAnswers())
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	if err := h.root("start", "--build"); err == nil || !strings.Contains(err.Error(), "--build") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldHideTheWebServerCommand(t *testing.T) {
	h := newHarness(t, nil)
	if err := h.root("--help"); err != nil {
		t.Fatal(err)
	}
	if strings.Contains(h.out.String(), "web-front") {
		t.Error("web-front is flowcli's own")
	}
}
