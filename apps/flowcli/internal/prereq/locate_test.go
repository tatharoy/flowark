package prereq

import (
	"path/filepath"
	"strings"
	"testing"
)

// finderRunner is a fakeRunner that also knows installs the PATH of this process does not show.
type finderRunner struct {
	fakeRunner
	found map[string][]string
}

func (f *finderRunner) Candidates(name string) []string { return f.found[name] }

func TestShouldFindAToolInstalledAfterFlowcliStarted(t *testing.T) {
	node := filepath.Join("pf", "nodejs", "node.exe")
	r := &finderRunner{found: map[string][]string{"node": {node}}}
	r.outputs = map[string]string{node + " --version": "v24.1.0"}
	s := New(r).Check(Node)
	if !s.OK || s.Path != node {
		t.Fatalf("%+v", s)
	}
}

func TestShouldPickTheUsableOneOfSeveral(t *testing.T) {
	old, good := filepath.Join("old", "java"), filepath.Join("good", "java")
	newer := filepath.Join("newer", "java")
	r := &finderRunner{found: map[string][]string{"java": {newer, good}}}
	r.paths = map[string]bool{"java": true}
	r.outputs = map[string]string{
		"java -version":     `openjdk version "17.0.1"`,
		old + " -version":   `openjdk version "17.0.1"`,
		good + " -version":  `openjdk version "21.0.5"`,
		newer + " -version": `openjdk version "25"`,
		good + "c -version": "javac 21.0.5", newer + "c -version": "javac 25",
	}
	if s := New(r).Check(Java); !s.OK || s.Path != newer {
		t.Errorf("running Flowark needs 21 or newer, the first that is: %+v", s)
	}
	// a build from source needs exactly the JDK 21 the Gradle toolchain names
	if s := New(r).Check(JDK); !s.OK || s.Path != good || s.Version != "21.0.5" {
		t.Errorf("JDK: %+v", s)
	}
}

func TestShouldNotTakeAJreForTheJdk(t *testing.T) {
	jre := filepath.Join("jre", "java")
	r := &finderRunner{found: map[string][]string{"java": {jre}}}
	r.outputs = map[string]string{jre + " -version": `openjdk version "21.0.5"`}
	s := New(r).Check(JDK)
	if s.OK || !strings.Contains(s.Detail, "JDK") {
		t.Fatalf("%+v", s)
	}
}

func TestShouldInstallTheJdkFromTheSameSourceAsJava(t *testing.T) {
	r := &fakeRunner{goos: "windows", paths: map[string]bool{"winget": true}}
	cmd, _, ok := New(r).InstallCommand(JDK)
	if !ok || !strings.Contains(strings.Join(cmd, " "), "EclipseAdoptium.Temurin.21.JDK") {
		t.Fatalf("%v %v", cmd, ok)
	}
}
