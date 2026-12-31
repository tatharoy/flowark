package prereq

import (
	"errors"
	"strings"
	"testing"
)

const oldComposeHelp = "Docker Compose\n\nUsage:\n  docker compose [command]\n\nAvailable Commands:\n  build       Build or rebuild services\n"

func TestShouldNotTakeTheMacJavaStubForAnInstalledJava(t *testing.T) {
	r := &fakeRunner{goos: "darwin", paths: map[string]bool{"java": true},
		outputs: map[string]string{"java -version": "The operation couldn’t be completed. Unable to locate a Java Runtime.\n"},
		errs:    map[string]error{"java -version": errors.New("exit status 1")}}
	for _, id := range []string{Java, JDK} {
		if s := New(r).Check(id); s.Found || !strings.Contains(s.Detail, "was not found") {
			t.Errorf("%s: %+v", id, s)
		}
	}
}

func TestShouldReportAnOldJavaRatherThanTheMacStub(t *testing.T) {
	r := &finderRunner{found: map[string][]string{"java": {"/old/java"}}}
	r.paths = map[string]bool{"java": true}
	r.outputs = map[string]string{"java -version": "Unable to locate a Java Runtime.", "/old/java -version": `openjdk version "11.0.11"`}
	if s := New(r).Check(Java); !s.Outdated || s.Version != "11.0.11" {
		t.Fatalf("%+v", s)
	}
}

func TestShouldMarkToolsThatAreTooOldAsOutdated(t *testing.T) {
	r := &fakeRunner{paths: map[string]bool{"java": true, "node": true},
		outputs: map[string]string{"java -version": `openjdk version "11.0.11"`, "node --version": "v12.18.4"}}
	for _, id := range []string{Java, JDK, Node} {
		if s := New(r).Check(id); !s.Found || s.OK || !s.Outdated {
			t.Errorf("%s: %+v", id, s)
		}
	}
}

func oldDocker() *fakeRunner {
	return &fakeRunner{goos: "darwin", paths: map[string]bool{"docker": true, "brew": true},
		outputs: map[string]string{
			"docker version --format {{.Client.Version}}": "20.10.2\nCannot connect to the Docker daemon\n",
			"docker compose version --short":              oldComposeHelp,
		},
		errs: map[string]error{"docker info --format {{.ServerVersion}}": errors.New("exit status 1"), "brew list --cask docker-desktop": errors.New("exit status 1")}}
}

func TestShouldSayWhichDockerIsTooOldAndNeverPrintItsHelp(t *testing.T) {
	tools := New(oldDocker())
	for _, id := range []string{Docker, Compose} {
		s := tools.Check(id)
		if !s.Outdated || !strings.Contains(s.Detail, "20.10.2") || !strings.Contains(s.Detail, "Compose v2") || strings.Contains(s.Detail, "Usage") {
			t.Errorf("%s: %+v", id, s)
		}
	}
}

func TestShouldAskToStartACurrentDockerThatIsNotRunning(t *testing.T) {
	r := oldDocker()
	r.outputs["docker version --format {{.Client.Version}}"] = "29.9.3"
	r.outputs["docker compose version --short"] = "2.40.1"
	if s := New(r).Check(Docker); s.Outdated || !strings.Contains(s.Detail, "open -a Docker") {
		t.Fatalf("%+v", s)
	}
}

func TestShouldUpdateDockerWithHomebrewOnlyWhenHomebrewInstalledIt(t *testing.T) {
	r := oldDocker()
	if cmd, note, ok := New(r).InstallCommand(Docker); ok || !strings.Contains(note, "docker.com") || strings.Index(note, "Quit the old Docker") > strings.Index(note, "brew install --cask --force docker-desktop") {
		t.Errorf("%v %q", cmd, note)
	}
	delete(r.errs, "brew list --cask docker-desktop")
	r.outputs["brew list --cask docker-desktop"] = "docker-desktop"
	if cmd, _, ok := New(r).InstallCommand(Compose); !ok || strings.Join(cmd, " ") != "brew upgrade --cask docker-desktop" {
		t.Errorf("%v %v", cmd, ok)
	}
}

func TestShouldSayWhichVersionHomebrewHas(t *testing.T) {
	r := &fakeRunner{goos: "darwin", paths: map[string]bool{"brew": true}, outputs: map[string]string{
		"brew info --json=v2 --cask docker-desktop": `{"formulae":[],"casks":[{"version":"4.103.0,249122"}]}`,
		"brew info --json=v2 --formula node@24":     "==> note\n" + `{"formulae":[{"versions":{"stable":"24.24.0"}}],"casks":[]}`,
	}}
	tools := New(r)
	if d, n, u := tools.Available(Docker), tools.Available(Node), tools.Available(UV); d != "Docker Desktop 4.103.0" || n != "24.24.0" || u != "" {
		t.Errorf("%q %q %q", d, n, u)
	}
}

func TestShouldLookWhereHomebrewKeepsVersionedPackages(t *testing.T) {
	for name, want := range map[string]string{"node": "/usr/local/opt/node@24/bin", "java": "/opt/homebrew/opt/openjdk@21/bin"} {
		if !contains(knownDirs("darwin", name, "/Users/x", func(string) string { return "" }), want) {
			t.Errorf("%s: %s is missing", name, want)
		}
	}
}

func TestShouldNameAPageForEveryToolWithoutHomebrew(t *testing.T) {
	for _, id := range All {
		if _, note, ok := New(&fakeRunner{goos: "darwin"}).InstallCommand(id); ok || !strings.Contains(note, "brew.sh") || strings.Count(note, "https://") != 2 {
			t.Errorf("%s: %q", id, note)
		}
	}
}
