package kube

import (
	"embed"
	"fmt"
	"io/fs"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
)

// Chart is the Helm chart of the repository (deploy/helm/flowark), embedded so a release user needs no checkout. A test keeps it identical
// to the original: copy the folder here when the chart changes.
//
//go:embed all:chart
var Chart embed.FS

// Images is what a build from source produces and loads into minikube.
var Images = []string{"flowark-api:local", "flowark-web:local", "flowark-agent:local"}

// Runner runs the programs: minikube, kubectl, helm and docker.
type Runner interface {
	// Run runs a command in dir with the terminal attached, so the person sees its progress.
	Run(dir string, argv ...string) error
	// Output runs a command and returns what it printed (both streams).
	Output(dir string, argv ...string) (string, error)
	// Start starts a program that keeps running after flowcli ends (the port-forward) and returns its process id.
	Start(argv ...string) (int, error)
	// Kill ends a program started with Start.
	Kill(pid int) error
}

// OSRunner runs real commands.
type OSRunner struct{}

func (OSRunner) Run(dir string, argv ...string) error {
	cmd := exec.Command(argv[0], argv[1:]...)
	cmd.Dir = dir
	cmd.Stdin, cmd.Stdout, cmd.Stderr = os.Stdin, os.Stdout, os.Stderr
	return cmd.Run()
}

func (OSRunner) Output(dir string, argv ...string) (string, error) {
	cmd := exec.Command(argv[0], argv[1:]...)
	cmd.Dir = dir
	out, err := cmd.CombinedOutput()
	return string(out), err
}

func (OSRunner) Start(argv ...string) (int, error) {
	cmd := exec.Command(argv[0], argv[1:]...)
	detach(cmd)
	if err := cmd.Start(); err != nil {
		return 0, err
	}
	pid := cmd.Process.Pid
	_ = cmd.Process.Release()
	return pid, nil
}

func (OSRunner) Kill(pid int) error {
	p, err := os.FindProcess(pid)
	if err != nil {
		return err
	}
	return p.Kill()
}

// Project is one Flowark installation in minikube.
type Project struct {
	Dir     string // where flowcli keeps the chart, the values and the Secrets (~/.flowark/minikube)
	Source  string // the Flowark source code, for a build from source
	Runner  Runner
	Probe   func(url string) error
	Sleep   func(time.Duration)
	Timeout time.Duration // how long to wait for Flowark to answer through the port-forward

	fromSource bool
	web        int
}

// NewProject is a project in dir that runs real commands and probes over HTTP.
func NewProject(dir string) *Project {
	return &Project{Dir: dir, Runner: OSRunner{}, Probe: httpProbe, Sleep: time.Sleep, Timeout: 3 * time.Minute, web: 5173}
}

func httpProbe(url string) error {
	client := &http.Client{Timeout: 4 * time.Second}
	resp, err := client.Get(url)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 400 {
		return fmt.Errorf("answered %d", resp.StatusCode)
	}
	return nil
}

func (p *Project) chartDir() string    { return filepath.Join(p.Dir, "chart") }
func (p *Project) valuesFile() string  { return filepath.Join(p.Dir, "values-flowark.yaml") }
func (p *Project) secretsFile() string { return filepath.Join(p.Dir, "secrets.yaml") }
func (p *Project) buildEnv() string    { return filepath.Join(p.Dir, "build.env") }
func (p *Project) forwardFile() string { return filepath.Join(p.Dir, "forward.pid") }

func kubectl(args ...string) []string {
	return append([]string{"kubectl", "--context", Context}, args...)
}
func helm(args ...string) []string {
	return append([]string{"helm", "--kube-context", Context}, args...)
}

// SetSource says where the Flowark source code is, for a build from source.
func (p *Project) SetSource(dir string) { p.Source = dir }

// Use points the commands at an installation that is already written (stop, status and logs need no Prepare). The port of the
// port-forward is read back from the file flowcli keeps.
func (p *Project) Use(fromSource bool) {
	p.fromSource = fromSource
	if _, port := p.readForward(); port > 0 {
		p.web = port
	}
}

// Directory is where flowcli keeps the files of this installation.
func (p *Project) Directory() string { return p.Dir }

// WebURL is where the web app answers through the port-forward.
func (p *Project) WebURL() string { return "http://localhost:" + strconv.Itoa(p.web) }

// Prepare writes the chart, the values and the Secrets (private: they hold the keys), and the .env of a source build.
func (p *Project) Prepare(spec Spec, fromSource bool) error {
	p.fromSource = fromSource
	if fromSource && p.Source == "" {
		return fmt.Errorf("building from source needs the folder of the Flowark source code: run flowcli setup --restart and give it")
	}
	if err := os.MkdirAll(p.Dir, 0o700); err != nil {
		return err
	}
	if err := writeChart(p.chartDir()); err != nil {
		return err
	}
	if err := os.WriteFile(p.valuesFile(), []byte(spec.Values), 0o644); err != nil {
		return err
	}
	if err := os.WriteFile(p.secretsFile(), []byte(spec.Secrets), 0o600); err != nil {
		return err
	}
	if fromSource {
		content, err := spec.Build.File()
		if err != nil {
			return err
		}
		if err := os.WriteFile(p.buildEnv(), []byte(content), 0o600); err != nil {
			return err
		}
	}
	p.web = spec.WebPort
	return nil
}

// writeChart writes the embedded chart into dir, replacing what is there.
func writeChart(dir string) error {
	_ = os.RemoveAll(dir)
	return fs.WalkDir(Chart, "chart", func(path string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		target := filepath.Join(dir, filepath.FromSlash(strings.TrimPrefix(strings.TrimPrefix(path, "chart"), "/")))
		if d.IsDir() {
			return os.MkdirAll(target, 0o755)
		}
		data, err := Chart.ReadFile(path)
		if err != nil {
			return err
		}
		return os.WriteFile(target, data, 0o644)
	})
}

// ClusterRunning reports whether minikube is running.
func (p *Project) ClusterRunning() bool {
	out, err := p.Runner.Output("", "minikube", "status", "--format", "{{.Host}}")
	return err == nil && strings.Contains(out, "Running")
}

// StartCluster starts minikube.
func (p *Project) StartCluster() error {
	return p.Runner.Run("", "minikube", "start", "--cpus", "4", "--memory", "6g")
}

// Up builds (or pulls), loads the images, creates the Secrets, installs the release and opens the port-forward.
func (p *Project) Up() error {
	if p.fromSource {
		compose := []string{"docker", "compose", "--project-name", "flowark-build", "--env-file", p.buildEnv(), "-f", filepath.Join(p.Source, "docker-compose.yml"), "--profile", "postgres", "build"}
		if err := p.Runner.Run(p.Source, compose...); err != nil {
			return fmt.Errorf("could not build the images from source: %w", err)
		}
		if err := p.Runner.Run("", append([]string{"minikube", "image", "load"}, Images...)...); err != nil {
			return fmt.Errorf("could not load the images into minikube: %w", err)
		}
	}
	if out, err := p.Runner.Output("", kubectl("create", "namespace", Namespace)...); err != nil && !strings.Contains(out, "AlreadyExists") {
		return fmt.Errorf("could not create the namespace %s: %w\n%s", Namespace, err, out)
	}
	if out, err := p.Runner.Output("", kubectl("apply", "-f", p.secretsFile())...); err != nil {
		return fmt.Errorf("could not create the Secrets: %w\n%s", err, out)
	}
	install := helm("upgrade", "--install", Release, p.chartDir(), "--namespace", Namespace,
		"-f", filepath.Join(p.chartDir(), "values-minikube.yaml"), "-f", p.valuesFile(), "--wait", "--timeout", "10m")
	if err := p.Runner.Run("", install...); err != nil {
		return fmt.Errorf("helm could not install Flowark (see: flowcli status, flowcli logs): %w", err)
	}
	return p.forward()
}

// forward opens the port-forward unless the one flowcli started earlier still answers.
func (p *Project) forward() error {
	if pid, _ := p.readForward(); pid > 0 {
		_ = p.Runner.Kill(pid)
	}
	pid, err := p.Runner.Start(kubectl("--namespace", Namespace, "port-forward", "svc/"+Release+"-web", strconv.Itoa(p.web)+":8080")...)
	if err != nil {
		return fmt.Errorf("could not open the port-forward: %w", err)
	}
	return os.WriteFile(p.forwardFile(), []byte(fmt.Sprintf("%d %d\n", pid, p.web)), 0o600)
}

func (p *Project) readForward() (pid, port int) {
	data, err := os.ReadFile(p.forwardFile())
	if err != nil {
		return 0, 0
	}
	fmt.Sscanf(strings.TrimSpace(string(data)), "%d %d", &pid, &port)
	return pid, port
}

func (p *Project) stopForward() {
	if pid, _ := p.readForward(); pid > 0 {
		_ = p.Runner.Kill(pid)
	}
	_ = os.Remove(p.forwardFile())
}

// WaitHealthy waits until the web app answers through the port-forward, and the API behind it.
func (p *Project) WaitHealthy() error {
	deadline := time.Now().Add(p.Timeout)
	var last error
	for {
		webErr := p.Probe(p.WebURL() + "/")
		apiErr := p.Probe(p.WebURL() + "/api/v1/products")
		if webErr == nil && apiErr == nil {
			return nil
		}
		if webErr != nil {
			last = fmt.Errorf("the web app does not answer on %s: %w", p.WebURL(), webErr)
		} else {
			last = fmt.Errorf("the API does not answer through the web app: %w", apiErr)
		}
		if time.Now().After(deadline) {
			return fmt.Errorf("%w; see what happened with: flowcli status and flowcli logs", last)
		}
		p.Sleep(3 * time.Second)
	}
}

// Stop closes the port-forward and removes the release; the data (the volume claim and the security key) is kept by the chart.
func (p *Project) Stop() error {
	p.stopForward()
	out, err := p.Runner.Output("", helm("uninstall", Release, "--namespace", Namespace)...)
	if err != nil && !strings.Contains(out, "not found") {
		return fmt.Errorf("could not stop Flowark: %w\n%s", err, out)
	}
	return nil
}

// Status lists the pods and says whether the port-forward answers.
func (p *Project) Status() (string, error) {
	out, err := p.Runner.Output("", kubectl("--namespace", Namespace, "get", "pods")...)
	line := "\nPort-forward: not running (flowcli start opens it)\n"
	if p.Probe(p.WebURL()+"/") == nil {
		line = "\nPort-forward: " + p.WebURL() + "\n"
	}
	return out + line, err
}

// Logs shows the end of a service's log: api, web or agent (all three when none is named).
func (p *Project) Logs(service string) error {
	services := []string{"api", "web", "agent"}
	if service != "" {
		services = []string{strings.TrimPrefix(service, Release+"-")}
	}
	for _, s := range services {
		if len(services) > 1 {
			fmt.Fprintf(os.Stdout, "==== %s ====\n", s)
		}
		if err := p.Runner.Run("", kubectl("--namespace", Namespace, "logs", "deployment/"+Release+"-"+s, "--tail", "200")...); err != nil && len(services) == 1 {
			return err
		}
	}
	return nil
}

// Existing looks for the release and the data volume of an earlier installation. A cluster that is not there means nothing was left.
func (p *Project) Existing() (docker.Existing, error) {
	var e docker.Existing
	out, err := p.Runner.Output("", helm("list", "--namespace", Namespace, "--short")...)
	if err != nil {
		return docker.Existing{}, nil
	}
	for _, line := range strings.Split(out, "\n") {
		if line = strings.TrimSpace(line); line == Release {
			e.Containers = append(e.Containers, "Helm release "+Release+" in the minikube namespace "+Namespace)
		}
	}
	pvc, err := p.Runner.Output("", kubectl("--namespace", Namespace, "get", "pvc", DataClaim, "-o", "name")...)
	if err == nil && strings.Contains(pvc, DataClaim) {
		e.Volume = DataClaim + " (volume claim in minikube)"
	}
	return e, nil
}

// Remove deletes the release and the agent's Secret. The data (the volume claim and the security key Secret) goes only when keepData is false.
func (p *Project) Remove(keepData bool) error {
	p.stopForward()
	if out, err := p.Runner.Output("", helm("uninstall", Release, "--namespace", Namespace)...); err != nil && !strings.Contains(out, "not found") {
		return fmt.Errorf("could not remove the release: %w\n%s", err, out)
	}
	_, _ = p.Runner.Output("", kubectl("--namespace", Namespace, "delete", "secret", AgentSecretsName, "--ignore-not-found")...)
	if !keepData {
		for _, args := range [][]string{{"delete", "pvc", DataClaim, "--ignore-not-found"}, {"delete", "secret", SecurityName, "--ignore-not-found"}} {
			if out, err := p.Runner.Output("", kubectl(append([]string{"--namespace", Namespace}, args...)...)...); err != nil {
				return fmt.Errorf("could not delete the data: %w\n%s", err, out)
			}
		}
	}
	return nil
}
