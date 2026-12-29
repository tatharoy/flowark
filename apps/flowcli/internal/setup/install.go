package setup

import (
	"fmt"
	"path/filepath"
	"strconv"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
)

// ---- 10. install and start (Docker Compose) ------------------------------------------------------------------------------

type installStep struct{ cat *catalog.Catalog }

func (installStep) ID() string                  { return "install" }
func (installStep) Title() string               { return "Install and start Flowark" }
func (installStep) Applies(s *state.State) bool { return installable(s) }
func (i installStep) Run(c *steps.Context) error {
	if c.State.Str("target") == "processes" && c.State.Str("version.source") != "source" {
		c.Prompter.Say("flowcli downloads the release, checks it and runs it as programs in the background." + dirNote(c.Env.Local != nil, func() string { return filepath.Dir(c.Env.Local.Directory()) }))
	} else if c.State.Str("target") == "processes" {
		c.Prompter.Say("flowcli builds Flowark from your source code and runs it as programs in the background. The first build takes several minutes." + dirNote(c.Env.Local != nil, func() string { return c.Env.Local.Directory() }))
	} else if c.State.Str("target") == "minikube" {
		c.Prompter.Say("Flowark runs in your local minikube cluster, installed with Helm." + dirNote(c.Env.Kube != nil, func() string { return c.Env.Kube.Directory() }))
	} else {
		c.Prompter.Say("Flowark runs in containers, started with Docker Compose." + dirNote(c.Env.Compose != nil, func() string { return c.Env.Compose.Directory() }))
	}
	yes, err := c.Prompter.Confirm(prompt.Question{ID: "install.now", Title: "Install and start Flowark now?"})
	if err != nil {
		return err
	}
	if !yes {
		c.Prompter.Say("Nothing was started. Run flowcli start whenever you are ready.")
		closing(c)
		return nil
	}
	start := Start
	if c.State.Str("target") == "processes" {
		start = func(c *steps.Context, cat *catalog.Catalog) error { return StartProcesses(c, cat, true) }
	}
	if err := start(c, i.cat); err != nil {
		return err
	}
	closing(c)
	return nil
}

func dirNote(have bool, dir func() string) string {
	if !have {
		return ""
	}
	return " The files go in " + dir() + "."
}

// installable reports whether flowcli installs and starts Flowark for the chosen target.
func installable(s *state.State) bool {
	t := s.Str("target")
	return t == "docker" || t == "minikube" || t == "processes"
}

// Start installs and starts Flowark for the chosen target, or applies changes to a running one (a key added later).
func Start(c *steps.Context, cat *catalog.Catalog) error {
	switch c.State.Str("target") {
	case "minikube":
		return StartKube(c, cat)
	case "processes":
		return StartProcesses(c, cat, false)
	}
	return StartDocker(c, cat)
}

// StartDocker writes the .env and the compose file from the saved answers, pulls the images (or builds from source), starts the
// containers and waits until they answer. `flowcli start` runs it again to apply changes, such as a key added later.
func StartDocker(c *steps.Context, cat *catalog.Catalog) error {
	compose := c.Env.Compose
	if compose == nil {
		return fmt.Errorf("Docker Compose is not available in this build")
	}
	s := c.State
	var resolve func(string) (string, error)
	if c.Env.Resolver != nil {
		resolve = func(ref string) (string, error) { return c.Env.Resolver.Resolve(secrets.Ref(ref)) }
	} else {
		resolve = func(string) (string, error) { return "", fmt.Errorf("no way to read secrets") }
	}
	env, err := docker.BuildEnv(docker.Inputs{State: s, Catalog: cat, Resolve: resolve})
	if err != nil {
		return err
	}

	// A port another program holds is moved for the database and the API; the web address was chosen by the person, so it must be free.
	if !s.Bool("install.done") && c.Env.PortFree != nil {
		if err := choosePorts(c, &env); err != nil {
			return err
		}
	} else {
		for key, answer := range map[string]string{"FLOWARK_API_HOST_PORT": "docker.port.api", "FLOWARK_PG_HOST_PORT": "docker.port.pg"} {
			if v := s.Str(answer); v != "" {
				env.Values[key] = v
			}
		}
	}

	fromSource := s.Str("version.source") == "source"
	if fromSource {
		compose.SetSource(s.Str("version.sourcepath"))
	}
	if err := compose.Prepare(env, fromSource); err != nil {
		return err
	}
	c.Prompter.Say("Starting Flowark. The first start downloads the images and can take a few minutes.")
	if err := compose.Up(); err != nil {
		return err
	}
	c.Prompter.Say("Waiting for Flowark to answer...")
	if err := compose.WaitHealthy(); err != nil {
		return err
	}
	s.Set("install.done", true)
	c.Prompter.Say("Flowark is running: " + compose.WebURL())
	if len(env.Missing) > 0 {
		c.Prompter.Say("Add what is still missing now (step by step: " + secretsDocs() + "), then run flowcli start so Flowark picks it up:")
		for _, n := range env.Missing {
			c.Prompter.Say("    flowcli secret set " + n)
		}
	}
	return nil
}

func choosePorts(c *steps.Context, env *docker.Env) error {
	s := c.State
	web := env.Port("FLOWARK_WEB_HOST_PORT", 5173)
	if !c.Env.PortFree(web) {
		return fmt.Errorf("port %d, the one in the address you chose, is used by another program: free it, or go back and choose another address", web)
	}
	for _, p := range []struct {
		env, answer string
		def         int
		what        string
	}{
		{"FLOWARK_API_HOST_PORT", "docker.port.api", 8080, "the API"},
		{"FLOWARK_PG_HOST_PORT", "docker.port.pg", 5432, "the database"},
	} {
		port := env.Port(p.env, p.def)
		moved := port
		for !c.Env.PortFree(moved) && moved < port+100 {
			moved++
		}
		if moved >= port+100 {
			return fmt.Errorf("no free port found near %d for %s", port, p.what)
		}
		if moved != port {
			c.Prompter.Say(fmt.Sprintf("Port %d is used by another program, so %s will use %d.", port, p.what, moved))
		}
		env.Values[p.env] = strconv.Itoa(moved)
		s.Set(p.answer, strconv.Itoa(moved))
	}
	return nil
}
