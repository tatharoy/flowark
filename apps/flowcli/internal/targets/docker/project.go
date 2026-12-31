package docker

import (
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

// Runner runs the docker command.
type Runner interface {
	// Run runs a command in dir with the terminal attached, so the person sees its progress.
	Run(dir string, argv ...string) error
	// Output runs a command and returns what it printed.
	Output(dir string, argv ...string) (string, error)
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

// ProjectName is the Compose project every flowcli run uses, so start, stop and logs find the same containers.
const ProjectName = "flowark"

// Project is one Flowark installation in Docker Compose.
type Project struct {
	Dir     string // where flowcli keeps the compose file and the .env (~/.flowark/docker)
	Source  string // the repository checkout to build from; "" for the released images
	Runner  Runner
	Probe   func(url string) error
	Sleep   func(time.Duration)
	Timeout time.Duration // how long to wait for the containers to answer

	fromSource bool
	api, web   int
}

// NewProject is a project in dir that runs real commands and probes over HTTP.
func NewProject(dir string) *Project {
	return &Project{Dir: dir, Runner: OSRunner{}, Probe: httpProbe, Sleep: time.Sleep, Timeout: 5 * time.Minute}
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

func (p *Project) composeFile() string {
	if p.fromSource {
		return filepath.Join(p.Source, "docker-compose.yml")
	}
	return filepath.Join(p.Dir, "docker-compose.yml")
}

func (p *Project) envFile() string { return filepath.Join(p.Dir, ".env") }

// workDir is where the commands run: the checkout when building from source (the compose file's folders are relative to it).
func (p *Project) workDir() string {
	if p.fromSource {
		return p.Source
	}
	return p.Dir
}

func (p *Project) base() []string {
	return []string{"docker", "compose", "--project-name", ProjectName, "--env-file", p.envFile(), "-f", p.composeFile(), "--profile", "postgres"}
}

// Prepare writes the compose file (released images) and the private .env.
func (p *Project) Prepare(env Env, fromSource bool) error {
	p.fromSource = fromSource
	if fromSource && p.Source == "" {
		return fmt.Errorf("building from source needs the folder of the Flowark source code: run flowcli setup --restart and give it")
	}
	if err := os.MkdirAll(p.Dir, 0o700); err != nil {
		return err
	}
	content, err := env.File()
	if err != nil {
		return err
	}
	if err := os.WriteFile(p.envFile(), []byte(content), 0o600); err != nil {
		return err
	}
	if !fromSource {
		if err := os.WriteFile(p.composeFile(), Compose, 0o644); err != nil {
			return err
		}
		// the compose file mounts a folder for extra vendor dialects; an empty one adds none
		if err := os.MkdirAll(filepath.Join(p.Dir, "dialects"), 0o755); err != nil {
			return err
		}
	}
	p.api, p.web = env.Port("FLOWARK_API_HOST_PORT", 8080), env.Port("FLOWARK_WEB_HOST_PORT", 5173)
	return nil
}

// Up pulls the released images (or builds from source) and starts the containers.
func (p *Project) Up() error {
	if p.fromSource {
		return p.Runner.Run(p.workDir(), append(p.base(), "up", "-d", "--build")...)
	}
	if err := p.Runner.Run(p.workDir(), append(p.base(), "pull")...); err != nil {
		return fmt.Errorf("could not pull the Flowark images (the lines above say why). \"unauthorized\" or \"denied\" means they are private: run docker login ghcr.io with a GitHub token that has read:packages (or log in to your own registry), then flowcli start. \"not found\" means they are not published: run flowcli setup --restart and build from source: %w", err)
	}
	return p.Runner.Run(p.workDir(), append(p.base(), "up", "-d")...)
}

// WebURL is where the web app answers.
func (p *Project) WebURL() string { return fmt.Sprintf("http://localhost:%d", p.web) }

// APIURL is where the API answers.
func (p *Project) APIURL() string { return fmt.Sprintf("http://localhost:%d", p.api) }

// WaitHealthy waits until the API reports ready and the web app answers.
func (p *Project) WaitHealthy() error {
	deadline := time.Now().Add(p.Timeout)
	var lastErr error
	for {
		apiErr := p.Probe(p.APIURL() + "/actuator/health/readiness")
		webErr := p.Probe(p.WebURL() + "/")
		if apiErr == nil && webErr == nil {
			return nil
		}
		if apiErr != nil {
			lastErr = fmt.Errorf("the API is not ready: %w", apiErr)
		} else {
			lastErr = fmt.Errorf("the web app is not ready: %w", webErr)
		}
		if time.Now().After(deadline) {
			return fmt.Errorf("%w; see what happened with: flowcli logs", lastErr)
		}
		p.Sleep(3 * time.Second)
	}
}

// Stop stops the containers and keeps their data.
func (p *Project) Stop() error { return p.Runner.Run(p.workDir(), append(p.base(), "stop")...) }

// Status lists the containers.
func (p *Project) Status() (string, error) {
	return p.Runner.Output(p.workDir(), append(p.base(), "ps", "--all")...)
}

// Logs shows the end of a service's log (all services when none is named).
func (p *Project) Logs(service string) error {
	args := append(p.base(), "logs", "--tail", "200")
	if service != "" {
		args = append(args, composeService(service))
	}
	return p.Runner.Run(p.workDir(), args...)
}

// Existing is what an earlier installation left in Docker.
type Existing struct {
	Containers []string // "name (status)"
	Volume     string   // the database volume, when it exists
}

// Any reports whether there is anything.
func (e Existing) Any() bool { return len(e.Containers) > 0 || e.Volume != "" }

// DatabaseVolume is the Compose volume that holds the PostgreSQL data.
const DatabaseVolume = ProjectName + "_pgdata"

// Existing looks for the containers and the database volume of an earlier installation. Docker being unavailable means nothing was left.
func (p *Project) Existing() (Existing, error) {
	var e Existing
	out, err := p.Runner.Output("", "docker", "ps", "-a", "--filter", "label=com.docker.compose.project="+ProjectName, "--format", "{{.Names}} ({{.Status}})")
	if err != nil {
		return Existing{}, nil
	}
	for _, line := range strings.Split(out, "\n") {
		if line = strings.TrimSpace(line); line != "" {
			e.Containers = append(e.Containers, line)
		}
	}
	vols, err := p.Runner.Output("", "docker", "volume", "ls", "--format", "{{.Name}}")
	if err == nil {
		for _, line := range strings.Split(vols, "\n") {
			if strings.TrimSpace(line) == DatabaseVolume {
				e.Volume = DatabaseVolume
			}
		}
	}
	return e, nil
}

// Remove deletes the containers and the network of the installation. The database volume goes only when keepData is false.
func (p *Project) Remove(keepData bool) error {
	ids, _ := p.Runner.Output("", "docker", "ps", "-aq", "--filter", "label=com.docker.compose.project="+ProjectName)
	if list := strings.Fields(ids); len(list) > 0 {
		// -v removes the unnamed volumes the images declare; the database volume has a name, so it stays
		if out, err := p.Runner.Output("", append([]string{"docker", "rm", "-f", "-v"}, list...)...); err != nil {
			return fmt.Errorf("could not remove the containers: %w\n%s", err, out)
		}
	}
	_, _ = p.Runner.Output("", "docker", "network", "rm", ProjectName+"_default") // already gone is fine
	if !keepData {
		if out, err := p.Runner.Output("", "docker", "volume", "rm", DatabaseVolume); err != nil && !strings.Contains(out, "No such volume") {
			return fmt.Errorf("could not remove the database volume: %w\n%s", err, out)
		}
	}
	return nil
}

// composeService maps the short names used for every target (api, web) to the Compose services of the PostgreSQL profile.
func composeService(name string) string {
	switch name {
	case "api":
		return "api-postgres"
	case "web":
		return "web-postgres"
	}
	return name
}

// Directory is where flowcli keeps the files of this installation.
func (p *Project) Directory() string { return p.Dir }

// SetSource says where the Flowark source code is, for a build from source.
func (p *Project) SetSource(dir string) { p.Source = dir }

// Use points the commands at the files of an installation that is already written (stop, status and logs need no Prepare).
func (p *Project) Use(fromSource bool) { p.fromSource = fromSource }

// Describe is the command that was run, for messages.
func Describe(argv []string) string { return strings.Join(argv, " ") }
