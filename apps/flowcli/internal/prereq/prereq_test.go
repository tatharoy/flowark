package prereq

import (
	"errors"
	"strings"
	"testing"
)

type fakeRunner struct {
	goos    string
	outputs map[string]string // "name arg arg" -> combined output
	errs    map[string]error
	paths   map[string]bool
	ran     [][]string
}

func (f *fakeRunner) GOOS() string { return f.goos }
func (f *fakeRunner) LookPath(name string) (string, error) {
	if f.paths[name] {
		return "/bin/" + name, nil
	}
	return "", errors.New("not found")
}
func (f *fakeRunner) Output(name string, args ...string) (string, error) {
	key := strings.TrimSpace(name + " " + strings.Join(args, " "))
	if err, ok := f.errs[key]; ok {
		return f.outputs[key], err
	}
	if out, ok := f.outputs[key]; ok {
		return out, nil
	}
	return "", errors.New("unexpected command " + key)
}
func (f *fakeRunner) Run(argv []string) error {
	f.ran = append(f.ran, argv)
	return nil
}

func TestShouldAcceptJava21AndRefuseOlder(t *testing.T) {
	cases := []struct {
		out string
		ok  bool
		ver string
	}{
		{`openjdk version "21.0.5" 2024-10-15 LTS`, true, "21.0.5"},
		{`openjdk version "17.0.9" 2023-10-17`, false, "17.0.9"},
		{`java version "1.8.0_391"`, false, "1.8.0_391"},
		{`openjdk version "25" 2025-09-16`, true, "25"},
	}
	for _, c := range cases {
		r := &fakeRunner{paths: map[string]bool{"java": true}, outputs: map[string]string{"java -version": c.out}}
		s := New(r).Check("java")
		if !s.Found || s.OK != c.ok || s.Version != c.ver {
			t.Errorf("%q -> %+v", c.out, s)
		}
		if !c.ok && s.Detail == "" {
			t.Errorf("%q: a version that is too old must say why", c.out)
		}
	}
}

func TestShouldReportAMissingTool(t *testing.T) {
	s := New(&fakeRunner{}).Check("java")
	if s.Found || s.OK || s.Detail == "" {
		t.Fatalf("%+v", s)
	}
}

func TestShouldAcceptUvAsTheWayToGetPython312(t *testing.T) {
	r := &fakeRunner{paths: map[string]bool{"uv": true}, outputs: map[string]string{"uv --version": "uv 0.11.26 (396ef7ce4 2026-06-30)"}}
	s := New(r).Check("uv")
	if !s.OK || s.Version != "0.11.26" {
		t.Fatalf("%+v", s)
	}
}

func TestShouldReadTheKubectlVersionNotTheBuildDate(t *testing.T) {
	out := "clientVersion:\n  buildDate: \"2026-05-13T12:00:00Z\"\n  gitVersion: v1.36.1\n  major: \"1\"\n"
	r := &fakeRunner{paths: map[string]bool{"kubectl": true}, outputs: map[string]string{"kubectl version --client --output=yaml": out}}
	if s := New(r).Check("kubectl"); !s.OK || s.Version != "1.36.1" {
		t.Fatalf("%+v", s)
	}
}

func TestShouldRequireNode20OrNewer(t *testing.T) {
	for out, ok := range map[string]bool{"v24.1.0": true, "v20.11.1": true, "v18.19.0": false} {
		r := &fakeRunner{paths: map[string]bool{"node": true}, outputs: map[string]string{"node --version": out}}
		if got := New(r).Check("node"); got.OK != ok {
			t.Errorf("%s -> %+v", out, got)
		}
	}
}

func TestShouldSayDockerIsNotRunningWhenTheDaemonDoesNotAnswer(t *testing.T) {
	r := &fakeRunner{
		paths:   map[string]bool{"docker": true},
		outputs: map[string]string{"docker info --format {{.ServerVersion}}": ""},
		errs:    map[string]error{"docker info --format {{.ServerVersion}}": errors.New("exit status 1")},
	}
	s := New(r).Check("docker")
	if !s.Found || s.OK || !strings.Contains(s.Detail, "running") {
		t.Fatalf("%+v", s)
	}
}

func TestShouldAcceptDockerWithComposeV2(t *testing.T) {
	r := &fakeRunner{
		paths: map[string]bool{"docker": true},
		outputs: map[string]string{
			"docker info --format {{.ServerVersion}}": "29.9.3",
			"docker compose version --short":          "2.40.1",
		},
	}
	tools := New(r)
	if s := tools.Check("docker"); !s.OK || s.Version != "29.9.3" {
		t.Errorf("docker %+v", s)
	}
	if s := tools.Check("compose"); !s.OK || s.Version != "2.40.1" {
		t.Errorf("compose %+v", s)
	}
}

func TestShouldPickThePackageManagerOfEachSystem(t *testing.T) {
	win := New(&fakeRunner{goos: "windows", paths: map[string]bool{"winget": true}})
	cmd, _, ok := win.InstallCommand("java")
	if !ok || cmd[0] != "winget" || !contains(cmd, "EclipseAdoptium.Temurin.21.JDK") {
		t.Errorf("windows java: %v", cmd)
	}
	mac := New(&fakeRunner{goos: "darwin", paths: map[string]bool{"brew": true}})
	cmd, _, ok = mac.InstallCommand("helm")
	if !ok || cmd[0] != "brew" || !contains(cmd, "helm") {
		t.Errorf("mac helm: %v", cmd)
	}
	deb := New(&fakeRunner{goos: "linux", paths: map[string]bool{"apt-get": true}})
	cmd, _, ok = deb.InstallCommand("java")
	if !ok || !contains(cmd, "openjdk-21-jdk") {
		t.Errorf("debian java: %v", cmd)
	}
	rpm := New(&fakeRunner{goos: "linux", paths: map[string]bool{"dnf": true}})
	cmd, _, ok = rpm.InstallCommand("java")
	if !ok || !contains(cmd, "java-21-openjdk-devel") {
		t.Errorf("fedora java: %v", cmd)
	}
}

func TestShouldSayWhenItCannotInstallATool(t *testing.T) {
	none := New(&fakeRunner{goos: "linux"})
	if _, note, ok := none.InstallCommand("java"); ok || note == "" {
		t.Errorf("without a package manager flowcli cannot install, and must say what to do (note %q)", note)
	}
	// Docker on Linux is installed by the person, never by flowcli.
	deb := New(&fakeRunner{goos: "linux", paths: map[string]bool{"apt-get": true}})
	if _, note, ok := deb.InstallCommand("docker"); ok || !strings.Contains(note, "docker") {
		t.Errorf("docker on linux: ok=%v note=%q", ok, note)
	}
}

func TestShouldInstallUvThroughItsOwnInstallerOnLinux(t *testing.T) {
	tools := New(&fakeRunner{goos: "linux", paths: map[string]bool{"apt-get": true, "curl": true}})
	cmd, _, ok := tools.InstallCommand("uv")
	if !ok || !strings.Contains(strings.Join(cmd, " "), "astral.sh/uv/install.sh") {
		t.Errorf("uv: %v", cmd)
	}
}

func TestShouldRunTheInstallCommandThroughTheRunner(t *testing.T) {
	r := &fakeRunner{goos: "windows", paths: map[string]bool{"winget": true}}
	tools := New(r)
	if err := tools.Install([]string{"winget", "install", "x"}); err != nil {
		t.Fatal(err)
	}
	if len(r.ran) != 1 || r.ran[0][0] != "winget" {
		t.Fatalf("ran %v", r.ran)
	}
}

func TestShouldNameEveryTool(t *testing.T) {
	tools := New(&fakeRunner{})
	for _, id := range All {
		if tools.Name(id) == "" {
			t.Errorf("tool %q needs a readable name", id)
		}
	}
}

func contains(list []string, s string) bool {
	for _, e := range list {
		if e == s {
			return true
		}
	}
	return false
}
