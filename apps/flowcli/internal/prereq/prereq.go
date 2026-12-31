// Package prereq finds the tools Flowark needs (a JDK, uv for Python, Node, Docker, kubectl, Helm, minikube), says how to
// install the missing ones from their standard source, and runs that installation when the person agrees.
package prereq

import (
	"encoding/json"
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
	OK      bool // found and new enough (and running, for Docker)
	// Outdated: it is there, but only installing a current one helps (too old, or a Java runtime where a JDK is needed).
	Outdated bool
	Detail   string // why it is not OK, for the person
	Path     string // where the usable program is (java, jdk, node and uv), so it can be run even when PATH does not show it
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
	Java: "Java 21 or newer", JDK: "JDK 21 (to build Flowark)", UV: "uv (installs Python 3.12)", Node: "Node.js 20 or newer", Docker: "Docker",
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
				return Status{Found: true, Outdated: true, Version: v, Detail: "Node " + v + " is too old: Flowark needs Node 20 or newer."}
			}
			return Status{Found: true, Version: v, OK: true, Path: path}
		})
	case Docker:
		if _, err := t.r.LookPath("docker"); err != nil {
			return missing
		}
		out, err := t.r.Output("docker", "info", "--format", "{{.ServerVersion}}")
		if err != nil {
			client := t.dockerClient()
			// Docker Desktop brings Compose, so an old one is reported before the person starts it for nothing.
			if client != "" && t.r.GOOS() != "linux" && majorOf(t.composeVersion()) < 2 {
				return Status{Found: true, Outdated: true, Version: client, Detail: "Docker " + client + " is too old: it has no Docker Compose v2, which Flowark needs."}
			}
			start := "start Docker Desktop (or the Docker service) and check again."
			if t.r.GOOS() == "darwin" {
				start = "start Docker Desktop (open it from Applications, or run: open -a Docker), wait until it says it is running, and check again."
			}
			return Status{Found: true, Version: client, Detail: strings.TrimSpace("Docker "+client) + " is installed but not running: " + start}
		}
		return Status{Found: true, Version: strings.TrimSpace(out), OK: true}
	case Compose:
		if _, err := t.r.LookPath("docker"); err != nil {
			return missing
		}
		v := t.composeVersion()
		if v == "" {
			with := ""
			if client := t.dockerClient(); client != "" {
				with = " in Docker " + client
			}
			return Status{Found: true, Outdated: true, Detail: "Docker Compose v2 was not found" + with + ": Flowark needs the docker compose command, version 2 or newer."}
		}
		if majorOf(v) < 2 {
			return Status{Found: true, Outdated: true, Version: v, Detail: "Docker Compose " + v + " is too old: Flowark needs Compose v2."}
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

// composeVersion is the version of the docker compose command, or "" when there is none. Early Docker releases answer
// "docker compose version" with their help text and no error, so only something that looks like a version counts.
func (t *Tools) composeVersion() string {
	out, err := t.r.Output("docker", "compose", "version", "--short")
	if err != nil {
		return ""
	}
	return versionLine(out)
}

// dockerClient is the version of the docker program, which answers when the engine is not running too.
func (t *Tools) dockerClient() string {
	out, _ := t.r.Output("docker", "version", "--format", "{{.Client.Version}}")
	return versionLine(out)
}

var versionLineRe = regexp.MustCompile(`(?m)^v?(\d+\.\d+[0-9A-Za-z.+-]*)\s*$`)

func versionLine(out string) string {
	if m := versionLineRe.FindStringSubmatch(out); m != nil {
		return m[1]
	}
	return ""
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
		if first == nil || (!first.Found && st.Found) {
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
	if first != nil && first.Found {
		return *first
	}
	return Status{Detail: t.Name(id) + " was not found."}
}

func (t *Tools) java(id, run, path string) Status {
	out, _ := t.r.Output(run, "-version")
	// every Mac has /usr/bin/java: without a Java installation it only prints this
	if strings.Contains(out, "Unable to locate a Java Runtime") {
		return Status{}
	}
	m := regexp.MustCompile(`version "([^"]+)"`).FindStringSubmatch(out)
	if m == nil {
		return Status{Found: true, Detail: "Java is installed but its version could not be read."}
	}
	v := m[1]
	if majorOf(v) < 21 { // also covers the old 1.8.0_391 style, whose major is 1
		return Status{Found: true, Outdated: true, Version: v, Detail: "Java " + v + " is too old: Flowark needs " + t.Name(id) + "."}
	}
	if id == JDK {
		if majorOf(v) != 21 {
			return Status{Found: true, Outdated: true, Version: v, Detail: "Java " + v + " was found, but building Flowark needs a JDK 21."}
		}
		javac := strings.TrimSuffix(path, ".exe")
		javac += "c"
		if strings.HasSuffix(path, ".exe") {
			javac += ".exe"
		}
		if _, err := t.r.Output(javac, "-version"); err != nil {
			return Status{Found: true, Outdated: true, Version: v, Detail: "Only a Java runtime was found: building Flowark needs the JDK 21 (with javac)."}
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

// downloads are the official pages, for people who install a tool themselves.
var downloads = map[string]string{
	Java: "https://adoptium.net/temurin/releases/?version=21", UV: "https://docs.astral.sh/uv/", Node: "https://nodejs.org/",
	Docker: "https://www.docker.com/products/docker-desktop/", Compose: "https://www.docker.com/products/docker-desktop/",
	Kubectl: "https://kubernetes.io/docs/tasks/tools/", Helm: "https://helm.sh/docs/intro/install/", Minikube: "https://minikube.sigs.k8s.io/docs/start/",
}

// Available is the version Homebrew would install, or "" when that is not known (another system, no Homebrew, no answer).
func (t *Tools) Available(id string) string {
	if t.r.GOOS() != "darwin" {
		return ""
	}
	if _, err := t.r.LookPath("brew"); err != nil {
		return ""
	}
	kind, name := "--formula", id
	switch id {
	case Java, JDK:
		kind, name = "--cask", "temurin@21"
	case Docker, Compose:
		kind, name = "--cask", "docker-desktop"
	case Node:
		name = "node@24"
	case Kubectl:
		name = "kubernetes-cli"
	}
	out, err := t.r.Output("brew", "info", "--json=v2", kind, name)
	if err != nil {
		return ""
	}
	var info struct {
		Formulae []struct {
			Versions struct{ Stable string }
		}
		Casks []struct{ Version string }
	}
	if i := strings.Index(out, "{"); i < 0 || json.NewDecoder(strings.NewReader(out[i:])).Decode(&info) != nil {
		return ""
	}
	v := ""
	if len(info.Casks) > 0 {
		v, _, _ = strings.Cut(info.Casks[0].Version, ",") // "4.103.0,249122" also holds a build number
	} else if len(info.Formulae) > 0 {
		v = info.Formulae[0].Versions.Stable
	}
	if v != "" && (id == Docker || id == Compose) {
		return "Docker Desktop " + v
	}
	return v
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
			return nil, "flowcli installs it with Homebrew, which was not found. Install Homebrew from https://brew.sh, open a new terminal and run flowcli setup again. Or install " +
				t.Name(id) + " yourself from " + downloads[id] + ".", false
		}
		if (id == Docker || id == Compose) && has("docker") {
			// Homebrew only updates a Docker Desktop it installed; it would refuse to replace another one.
			if _, err := t.r.Output("brew", "list", "--cask", "docker-desktop"); err == nil {
				return []string{"brew", "upgrade", "--cask", "docker-desktop"}, "quit Docker Desktop first; it may ask for your Mac password", true
			}
			// A new app cannot talk to an old engine that still runs in the background, so quitting comes first.
			return nil, "This Docker was not installed with Homebrew, so update it yourself:\n" +
				"  1. Quit the old Docker completely: the whale in the menu bar, then Quit Docker Desktop. If it keeps running, restart your Mac.\n" +
				"  2. In another terminal run: brew install --cask --force docker-desktop\n" +
				"     (or download it from " + downloads[Docker] + "). It replaces the app; back up containers and volumes you need first.\n" +
				"  3. Start it with: open -a Docker, wait until it says it is running, then check again here.", false
		}
		formula := map[string][]string{
			Java: {"install", "--cask", "temurin@21"}, UV: {"install", "uv"}, Node: {"install", "node@24"},
			Docker: {"install", "--cask", "docker-desktop"}, Kubectl: {"install", "kubectl"}, Helm: {"install", "helm"},
			Minikube: {"install", "minikube"},
		}
		args, known := formula[id]
		if !known {
			return nil, "Docker Compose v2 comes with Docker Desktop: update Docker Desktop.", false
		}
		note := ""
		if id == Java || id == Docker {
			note = "it may ask for your Mac password"
		}
		return append([]string{"brew"}, args...), note, true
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
