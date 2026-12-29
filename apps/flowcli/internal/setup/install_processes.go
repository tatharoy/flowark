package setup

import (
	"fmt"
	"strconv"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prereq"
	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/processes"
)

// StartProcesses runs Flowark as programs on this machine: it checks the tools, downloads the release or builds from the source
// code (when asked, or when something is not there yet), starts the API, the agent and the web app, and waits until they answer. A running Flowark is
// stopped first, so `flowcli start` applies changes, such as a key added later.
func StartProcesses(c *steps.Context, cat *catalog.Catalog, rebuild bool) error {
	k := c.Env.Local
	if k == nil {
		return fmt.Errorf("running as programs is not available in this build")
	}
	s := c.State
	k.SetSource(s.Str("version.sourcepath"))
	ai := s.Bool("ai.enabled")

	fromRelease := s.Str("version.source") != "source"
	need, what := []string{prereq.JDK, prereq.Node}, "build and run"
	if fromRelease {
		need, what = []string{prereq.Java}, "run"
	}
	if ai {
		need = append(need, prereq.UV)
	}
	paths := map[string]string{}
	for _, id := range need {
		if err := ensureTool(c, id); err != nil {
			return err
		}
		st := c.Env.Tools.Check(id)
		if !st.OK {
			return fmt.Errorf("%s is needed to %s Flowark: install it, then run flowcli start", c.Env.Tools.Name(id), what)
		}
		paths[id] = st.Path
	}
	tools := processes.Tools{Java: paths[prereq.JDK], Node: paths[prereq.Node], UV: paths[prereq.UV]}
	if fromRelease {
		tools.Java = paths[prereq.Java]
		// downloaded before anything is stopped, so a failed download leaves a running Flowark alone
		if err := fetchRelease(c, k, ai); err != nil {
			return err
		}
	} else {
		k.UseRelease("", "")
	}
	var unread []string
	if ai && c.Env.CLIs != nil {
		chosen := s.List("ai.tools")
		for _, t := range cat.CLITools {
			if !inList(chosen, t.Tool) {
				continue
			}
			path, _, ok := c.Env.CLIs.Find(t.ID)
			if !ok {
				tool, _ := cat.Tool(t.Tool)
				unread = append(unread, fmt.Sprintf("AI Assist cannot read %s: %s is not installed (flowcli setup --restart offers it).", tool.Name, t.ID))
				continue
			}
			if t.ID == "dtctl" {
				tools.Dtctl = path
			} else {
				tools.Pup = path
			}
		}
	}

	resolve := func(string) (string, error) { return "", fmt.Errorf("no way to read secrets") }
	if c.Env.Resolver != nil {
		resolve = func(ref string) (string, error) { return c.Env.Resolver.Resolve(secrets.Ref(ref)) }
	}

	if err := k.Stop(); err != nil {
		return err
	}
	want := processes.Ports{API: 8080, Agent: 8090, Web: 5173}
	saved := k.SavedPorts()
	if saved.API > 0 {
		want.API = saved.API
	}
	if saved.Agent > 0 {
		want.Agent = saved.Agent
	}
	if port, err := strconv.Atoi(docker.LocalPort(s.Str("security.cors"))); err == nil {
		want.Web = port
	}
	ports, err := k.FreePorts(want)
	if err != nil {
		return err
	}
	if ports.API != want.API {
		c.Prompter.Say(fmt.Sprintf("Port %d is used by another program, so the API will use %d.", want.API, ports.API))
	}
	if ai && ports.Agent != want.Agent {
		c.Prompter.Say(fmt.Sprintf("Port %d is used by another program, so the agent will use %d.", want.Agent, ports.Agent))
	}
	if ports.Web != want.Web {
		address := processes.WebOrigin(s.Str("security.cors"), ports.Web)
		c.Prompter.Say(fmt.Sprintf("Port %d is used by another program, so Flowark opens at %s.", want.Web, address))
		s.Set("security.cors", address)
	}

	spec, err := processes.BuildSpec(processes.Inputs{State: s, Catalog: cat, Dir: k.Directory(), Ports: ports, Resolve: resolve})
	if err != nil {
		return err
	}
	spec.Tools = tools
	if rebuild || !k.Built(spec.AI) {
		if err := k.Build(spec); err != nil {
			return err
		}
	}
	c.Prompter.Say("Starting Flowark and waiting for it to answer...")
	if err := k.Up(spec); err != nil {
		return err
	}
	s.Set("install.done", true)
	hint := "after changing the source, flowcli start --build"
	if fromRelease {
		hint = "version " + s.Str("version.release") + "; to change it, flowcli start --version 1.2.3, and the data stays"
	}
	c.Prompter.Say("Flowark is running: " + k.WebURL() + " (flowcli stop stops it; " + hint + ")")
	for _, line := range unread {
		c.Prompter.Say(line)
	}
	if len(spec.Missing) > 0 {
		c.Prompter.Say("Add what is still missing now (step by step: " + secretsDocs() + "), then run flowcli start so Flowark picks it up:")
		for _, n := range spec.Missing {
			if _, isSecret := s.Secrets[n]; isSecret {
				c.Prompter.Say("    flowcli secret set " + n)
			} else {
				c.Prompter.Say("    set the environment variable " + n)
			}
		}
	}
	return nil
}

// fetchRelease settles which version runs (the saved one; at first flowcli's own, else the latest) and downloads its files.
func fetchRelease(c *steps.Context, k steps.Local, ai bool) error {
	s := c.State
	base := c.Env.Get("FLOWCLI_BASE_URL")
	if base == "" {
		base = s.Str("version.baseurl")
	}
	version := s.Str("version.release")
	if version == "" {
		version = ownRelease(c)
	}
	if version == latest {
		v, err := k.LatestRelease(base)
		if err != nil {
			return err
		}
		version = v
	}
	k.UseRelease(version, base)
	if err := k.Fetch(ai); err != nil {
		return err
	}
	s.Set("version.release", version)
	if own := ownRelease(c); own != latest && own != version {
		c.Prompter.Say(fmt.Sprintf("Flowark %s runs; this flowcli is %s. To move to it: flowcli start --version %s", version, own, own))
	}
	return nil
}
