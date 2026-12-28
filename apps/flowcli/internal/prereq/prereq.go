// Package prereq finds the tools Flowark needs (a JDK, uv for Python, Node, Docker, kubectl, Helm, minikube), says how to
// install the missing ones from their standard source, and runs that installation when the person agrees.
package prereq

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"strconv"
	"strings"
)

// Tool ids.
const (
	Java     = "java"
	UV       = "uv"
	Node     = "node"
	Docker   = "docker"
	Compose  = "compose"
	Kubectl  = "kubectl"
	Helm     = "helm"
	Minikube = "minikube"
	// JDK is a Java 21 development kit, which building Flowark from source needs (the Gradle build asks for exactly 21).
	JDK = "jdk"
)

// All lists every tool flowcli knows about.
var All = []string{Java, JDK, UV, Node, Docker, Compose, Kubectl, Helm, Minikube}

// Status is the result of looking for one tool.
type Status struct {
	Found   bool
	Version string
	OK      bool   // found and new enough (and running, for Docker)
	Detail  string // why it is not OK, for the person
	Path    string // where the usable program is (java, jdk, node and uv), so it can be run even when PATH does not show it
}

// Runner is the operating system, so tests can replace it.
type Runner interface {
	GOOS() string
	LookPath(name string) (string, error)
	// Output runs a command and returns its combined output (java prints its version on stderr).
	Output(name string, args ...string) (string, error)
	// Run runs an installation command with the terminal attached, so the person sees its progress and prompts.
	Run(argv []string) error
}

// Tools implements the checks and installers over a Runner.
type Tools struct{ r Runner }

// New returns the prerequisite checks over a runner.
func New(r Runner) *Tools { return &Tools{r: r} }

// OS is the real operating system.
type OS struct{}

// finder is a Runner that also looks where installers put programs: PATH of a running process does not change, so a tool installed
// a moment ago is not on it.
type finder interface{ Candidates(name string) []string }

func (OS) GOOS() string                         { return runtime.GOOS }
func (OS) LookPath(name string) (string, error) { return exec.LookPath(name) }
func (OS) Output(name string, args ...string) (string, error) {
	out, err := exec.Command(name, args...).CombinedOutput()
	return string(out), err
}
func (OS) Run(argv []string) error {
	cmd := exec.Command(argv[0], argv[1:]...)
	cmd.Stdin, cmd.Stdout, cmd.Stderr = os.Stdin, os.Stdout, os.Stderr
	return cmd.Run()
}

var names = map[string]string{
	Java: "Java 21 (JDK)", JDK: "JDK 21 (to build Flowark)", UV: "uv (installs Python 3.12)", Node: "Node.js 20 or newer", Docker: "Docker",
	Compose: "Docker Compose v2", Kubectl: "kubectl", Helm: "Helm", Minikube: "minikube",
}

// Name is how the person knows the tool.
func (t *Tools) Name(id string) string {
	if n, ok := names[id]; ok {
		return n
	}
	return id
}

var versionRe = regexp.MustCompile(`\d+(?:\.\d+)*(?:_\d+)?`)

func majorOf(v string) int {
	n, _ := strconv.Atoi(strings.SplitN(v, ".", 2)[0])
	return n
}

// Check looks for a tool and reports whether it is usable.
func (t *Tools) Check(id string) Status {
	missing := Status{Detail: t.Name(id) + " was not found."}
	switch id {
	case Java, JDK:
		return t.best("java", func(run, path string) Status { return t.java(id, run, path) })
	case UV:
		return t.best("uv", func(run, path string) Status {
			out, _ := t.r.Output(run, "--version")
			return Status{Found: true, Version: versionRe.FindString(out), OK: true, Path: path}
		})
	case Node:
		return t.best("node", func(run, path string) Status {
			out, _ := t.r.Output(run, "--version")
			v := strings.TrimPrefix(strings.TrimSpace(out), "v")
			if majorOf(v) < 20 {
				return Status{Found: true, Version: v, Detail: "Node " + v + " is too old: Flowark needs Node 20 or newer."}
			}
			return Status{Found: true, Version: v, OK: true, Path: path}
		})
	case Docker:
		if _, err := t.r.LookPath("docker"); err != nil {
			return missing
		}
		out, err := t.r.Output("docker", "info", "--format", "{{.ServerVersion}}")
		if err != nil {
			return Status{Found: true, Detail: "Docker is installed but not running: start Docker Desktop (or the Docker service) and check again."}
		}
		return Status{Found: true, Version: strings.TrimSpace(out), OK: true}
	case Compose:
		if _, err := t.r.LookPath("docker"); err != nil {
			return missing
		}
		out, err := t.r.Output("docker", "compose", "version", "--short")
		if err != nil {
			return Status{Found: true, Detail: "Docker Compose v2 was not found (the docker compose command)."}
		}
		v := strings.TrimPrefix(strings.TrimSpace(out), "v")
		if majorOf(v) < 2 {
			return Status{Found: true, Version: v, Detail: "Docker Compose " + v + " is too old: Flowark needs Compose v2."}
		}
		return Status{Found: true, Version: v, OK: true}
	case Kubectl:
		if _, err := t.r.LookPath("kubectl"); err != nil {
			return missing
		}
		out, _ := t.r.Output("kubectl", "version", "--client", "--output=yaml")
		m := regexp.MustCompile(`gitVersion:\s*v?(\d+(?:\.\d+)*)`).FindStringSubmatch(out)
		if m == nil {
			return Status{Found: true, OK: true}
		}
		return Status{Found: true, Version: m[1], OK: true}
	case Helm:
		return t.simple("helm", []string{"version", "--short"}, 0, "helm")
	case Minikube:
		return t.simple("minikube", []string{"version", "--short"}, 0, "minikube")
	}
	return Status{Detail: "unknown tool " + id}
}

// best checks the program on the PATH and then the other places it may be installed, and gives the first usable one; when none is,
// what was wrong with the first one found.
func (t *Tools) best(name string, check func(run, path string) Status) Status {
	id := name
	var first *Status
	try := func(run, path string) (Status, bool) {
		st := check(run, path)
		if st.OK {
			return st, true
		}
		if first == nil {
			first = &st
		}
		return st, false
	}
	seen := map[string]bool{}
	if p, err := t.r.LookPath(name); err == nil {
		seen[filepath.Clean(p)] = true
		if st, ok := try(name, p); ok {
			return st
		}
	}
	if f, ok := t.r.(finder); ok {
		for _, p := range f.Candidates(name) {
			if seen[filepath.Clean(p)] {
				continue
			}
			seen[filepath.Clean(p)] = true
			if st, ok := try(p, p); ok {
				return st
			}
		}
	}
	if first != nil {
		return *first
	}
	return Status{Detail: t.Name(id) + " was not found."}
}

func (t *Tools) java(id, run, path string) Status {
	out, _ := t.r.Output(run, "-version")
	m := regexp.MustCompile(`version "([^"]+)"`).FindStringSubmatch(out)
	if m == nil {
		return Status{Found: true, Detail: "Java is installed but its version could not be read."}
	}
	v := m[1]
	if majorOf(v) < 21 { // also covers the old 1.8.0_391 style, whose major is 1
		return Status{Found: true, Version: v, Detail: "Java " + v + " is too old: Flowark needs Java 21."}
	}
	if id == JDK {
		if majorOf(v) != 21 {
			return Status{Found: true, Version: v, Detail: "Java " + v + " was found, but building Flowark needs a JDK 21."}
		}
		javac := strings.TrimSuffix(path, ".exe")
		javac += "c"
		if strings.HasSuffix(path, ".exe") {
			javac += ".exe"
		}
		if _, err := t.r.Output(javac, "-version"); err != nil {
			return Status{Found: true, Version: v, Detail: "Only a Java runtime was found: building Flowark needs the JDK 21 (with javac)."}
		}
	}
	return Status{Found: true, Version: v, OK: true, Path: path}
}

// simple handles tools where being found and answering is enough.
func (t *Tools) simple(bin string, args []string, minMajor int, label string) Status {
	if _, err := t.r.LookPath(bin); err != nil {
		return Status{Detail: t.Name(bin) + " was not found."}
	}
	out, _ := t.r.Output(bin, args...)
	v := versionRe.FindString(out)
	if v == "" {
		return Status{Found: true, OK: true}
	}
	if minMajor > 0 && majorOf(v) < minMajor {
		return Status{Found: true, Version: v, Detail: fmt.Sprintf("%s %s is too old.", label, v)}
	}
	return Status{Found: true, Version: v, OK: true}
}

// InstallCommand says how to install a missing tool from its standard source on this machine. ok is false when flowcli
// will not or cannot do it; the note then says what the person should do.
func (t *Tools) InstallCommand(id string) (cmd []string, note string, ok bool) {
	os := t.r.GOOS()
	if id == JDK {
		id = Java
	}
	has := func(bin string) bool { _, err := t.r.LookPath(bin); return err == nil }

	switch os {
	case "windows":
		if !has("winget") {
			return nil, "Install " + t.Name(id) + " yourself: winget (App Installer) is not available on this machine.", false
		}
		ids := map[string]string{
			Java: "EclipseAdoptium.Temurin.21.JDK", UV: "astral-sh.uv", Node: "OpenJS.NodeJS.LTS", Docker: "Docker.DockerDesktop",
			Kubectl: "Kubernetes.kubectl", Helm: "Helm.Helm", Minikube: "Kubernetes.minikube",
		}
		pkg, known := ids[id]
		if !known {
			return nil, "Docker Compose v2 comes with Docker Desktop: update Docker Desktop.", false
		}
		return []string{"winget", "install", "--id", pkg, "--exact", "--accept-source-agreements", "--accept-package-agreements"}, "", true
	case "darwin":
		if !has("brew") {
			return nil, "Install Homebrew from https://brew.sh first, or install " + t.Name(id) + " yourself.", false
		}
		formula := map[string][]string{
			Java: {"install", "--cask", "temurin@21"}, UV: {"install", "uv"}, Node: {"install", "node"},
			Docker: {"install", "--cask", "docker"}, Kubectl: {"install", "kubectl"}, Helm: {"install", "helm"},
			Minikube: {"install", "minikube"},
		}
		args, known := formula[id]
		if !known {
			return nil, "Docker Compose v2 comes with Docker Desktop: update Docker Desktop.", false
		}
		return append([]string{"brew"}, args...), "", true
	case "linux":
		if id == Docker || id == Compose {
			return nil, "Install Docker with your distribution's instructions (https://docs.docker.com/engine/install/): flowcli does not install the Docker engine itself, because it needs your system's own repository and a service start.", false
		}
		if id == UV {
			if has("curl") {
				return []string{"sh", "-c", "curl -LsSf https://astral.sh/uv/install.sh | sh"}, "uv's own installer, from astral.sh", true
			}
			return nil, "Install uv from https://docs.astral.sh/uv/ (it needs curl, which was not found).", false
		}
		if has("apt-get") {
			pkgs := map[string]string{Java: "openjdk-21-jdk", Node: "nodejs"}
			if p, known := pkgs[id]; known {
				return []string{"sudo", "apt-get", "install", "-y", p}, "needs administrator rights (sudo)", true
			}
			return nil, "Install " + t.Name(id) + " from its own instructions: it is not in the standard Debian or Ubuntu repositories.", false
		}
		if has("dnf") {
			pkgs := map[string]string{Java: "java-21-openjdk-devel", Node: "nodejs"}
			if p, known := pkgs[id]; known {
				return []string{"sudo", "dnf", "install", "-y", p}, "needs administrator rights (sudo)", true
			}
			return nil, "Install " + t.Name(id) + " from its own instructions.", false
		}
		return nil, "No supported package manager (apt or dnf) was found: install " + t.Name(id) + " yourself.", false
	}
	return nil, "Install " + t.Name(id) + " yourself.", false
}

// Install runs an installation command, with the terminal attached.
func (t *Tools) Install(cmd []string) error { return t.r.Run(cmd) }
