package setup

import (
	"fmt"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/kube"
)

// StartKube installs Flowark in minikube from the saved answers: it starts minikube when it is not running (after asking), builds and
// loads the images or pulls them, creates the Secrets, installs the Helm release, opens the port-forward and waits until it answers.
// `flowcli start` runs it again to apply changes, such as a key added later.
func StartKube(c *steps.Context, cat *catalog.Catalog) error {
	k := c.Env.Kube
	if k == nil {
		return fmt.Errorf("minikube is not available in this build")
	}
	s := c.State

	if !k.ClusterRunning() {
		c.Prompter.Say("minikube is not running.")
		yes, err := c.Prompter.Confirm(prompt.Question{
			ID: "minikube.start", Title: "Start it now? (minikube start --cpus 4 --memory 6g)",
			Help: "Flowark needs a running cluster. The first start of minikube downloads its base image and takes a few minutes.",
		})
		if err != nil {
			return err
		}
		if !yes {
			return fmt.Errorf("minikube is not running: start it, then run flowcli start")
		}
		if err := k.StartCluster(); err != nil {
			return fmt.Errorf("could not start minikube: %w", err)
		}
	}

	var resolve func(string) (string, error)
	if c.Env.Resolver != nil {
		resolve = func(ref string) (string, error) { return c.Env.Resolver.Resolve(secrets.Ref(ref)) }
	} else {
		resolve = func(string) (string, error) { return "", fmt.Errorf("no way to read secrets") }
	}
	spec, err := kube.BuildSpec(kube.Inputs{State: s, Catalog: cat, Resolve: resolve})
	if err != nil {
		return err
	}
	if !s.Bool("install.done") && c.Env.PortFree != nil && !c.Env.PortFree(spec.WebPort) {
		return fmt.Errorf("port %d, the one in the address you chose, is used by another program: free it, or go back and choose another address", spec.WebPort)
	}

	fromSource := s.Str("version.source") == "source"
	if fromSource {
		k.SetSource(s.Str("version.sourcepath"))
	}
	if err := k.Prepare(spec, fromSource); err != nil {
		return err
	}
	if fromSource {
		c.Prompter.Say("Building the images from source and loading them into minikube. This takes several minutes the first time.")
	} else {
		c.Prompter.Say("Installing Flowark. minikube pulls the images from the registry, which can take a few minutes.")
	}
	if err := k.Up(); err != nil {
		return err
	}
	c.Prompter.Say("Waiting for Flowark to answer...")
	if err := k.WaitHealthy(); err != nil {
		return err
	}
	s.Set("install.done", true)
	c.Prompter.Say("Flowark is running: " + k.WebURL() + " (flowcli keeps a port-forward open; flowcli stop closes it)")
	if len(spec.Missing) > 0 {
		c.Prompter.Say("Add what is still missing now (step by step: " + secretsDocs() + "), then run flowcli start so Flowark picks it up:")
		for _, n := range spec.Missing {
			c.Prompter.Say("    flowcli secret set " + n)
		}
	}
	return nil
}
