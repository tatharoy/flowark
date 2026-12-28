package setup

import (
	"fmt"
	"sort"
	"strings"

	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
)

// ExistingResult says what to do after the question about an earlier setup.
type ExistingResult struct {
	Proceed bool // go on with setup
	Reset   bool // the saved answers were already forgotten here: do not forget them again
}

// The secrets the database needs, so they stay when its data stays: the password it was created with, and the key that encrypts what
// Flowark stored in it.
var databaseSecrets = []string{"FLOWARK_PG_PASSWORD", "FLOWARK_SECURITY_SECRET"}

// HandleExisting looks for an earlier setup on this machine (saved answers, Docker containers, the database volume, stored secrets),
// says what it found and asks whether to keep it or delete it and start again. When the database volume exists it asks separately whether
// its data stays: then the database password and the security key stay too, because the data needs them.
func HandleExisting(c *steps.Context, restart bool) (ExistingResult, error) {
	s := c.State
	dockerFound, kubeFound, localFound := existingDocker(c), existingKube(c), existingLocal(c)
	found := docker.Existing{
		Containers: append(append(append([]string{}, dockerFound.Containers...), kubeFound.Containers...), localFound.Containers...),
		Volume:     joinVolumes(joinVolumes(dockerFound.Volume, kubeFound.Volume), localFound.Volume),
	}
	complete := s.Bool("setup.complete")
	anything := complete || found.Any() || (restart && len(s.Done) > 0)
	if !anything {
		return ExistingResult{Proceed: true}, nil
	}

	c.Prompter.Say("A Flowark setup already exists on this machine:")
	switch {
	case complete:
		c.Prompter.Say("  Saved answers:  " + s.Path() + " (setup is complete)")
	case len(s.Done) > 0:
		c.Prompter.Say("  Saved answers:  " + s.Path() + " (setup was not finished)")
	}
	for _, line := range found.Containers {
		c.Prompter.Say("  Installed:      " + line)
	}
	if found.Volume != "" {
		c.Prompter.Say("  Database data:  " + found.Volume)
	}
	if names := secretNames(c); len(names) > 0 {
		c.Prompter.Say("  Secrets:        " + strings.Join(names, ", ") + " (in " + storeName(c) + ")")
	}

	action, err := c.Prompter.Select(prompt.Question{
		ID: "existing.action", Title: "What do you want to do with it?",
		Options: []prompt.Option{
			{Value: "keep", Label: "Keep it"},
			{Value: "delete", Label: "Delete it and set up again (what was installed, saved answers and secrets)"},
		},
		Default: "keep",
	})
	if err != nil {
		return ExistingResult{}, err
	}
	if action == "keep" {
		if complete || restart {
			c.Prompter.Say("Nothing was changed. Use flowcli start, stop, status or logs, or run flowcli setup --restart to set it up again.")
			return ExistingResult{}, nil
		}
		return ExistingResult{Proceed: true}, nil // an unfinished setup carries on where it stopped
	}

	keepData := false
	if found.Volume != "" {
		keepData, err = c.Prompter.Confirm(prompt.Question{
			ID: "existing.keepdata", Title: "Keep the database data?",
			Help: "Yes keeps " + found.Volume + " and, because the data needs them, the database password and the security key. " +
				"No deletes everything in Flowark: the demo data and anything you added.",
		})
		if err != nil {
			return ExistingResult{}, err
		}
		if !keepData {
			sure, err := c.Prompter.Confirm(prompt.Question{
				ID: "existing.sure", Title: "Delete the database data for good? This cannot be undone.",
			})
			if err != nil {
				return ExistingResult{}, err
			}
			if !sure {
				c.Prompter.Say("Nothing was changed.")
				return ExistingResult{}, nil
			}
		}
	}

	if c.Env.Compose != nil && dockerFound.Any() {
		if err := c.Env.Compose.Remove(keepData); err != nil {
			return ExistingResult{}, err
		}
		c.Prompter.Say("Removed the Docker containers" + map[bool]string{true: "; the database data is kept.", false: " and the database data."}[keepData])
	}
	if c.Env.Kube != nil && kubeFound.Any() {
		if err := c.Env.Kube.Remove(keepData); err != nil {
			return ExistingResult{}, err
		}
		c.Prompter.Say("Removed Flowark from minikube" + map[bool]string{true: "; the data is kept.", false: " and its data."}[keepData])
	}

	if c.Env.Local != nil && localFound.Any() {
		if err := c.Env.Local.Remove(keepData); err != nil {
			return ExistingResult{}, err
		}
		c.Prompter.Say("Stopped and removed the programs" + map[bool]string{true: "; the database files are kept.", false: " and their data."}[keepData])
	}

	keep := map[string]bool{}
	if keepData {
		for _, n := range databaseSecrets {
			keep[n] = true
		}
	}
	envFile := ""
	if c.Env.EnvFile.Path != "" {
		envFile = c.Env.EnvFile.Path
	} else {
		envFile = envPath(c)
	}
	var removed, left []string
	for _, n := range secretNames(c) {
		if keep[n] {
			continue
		}
		done, err := secrets.Remove(secrets.Ref(s.Secrets[n]), envFile)
		switch {
		case err != nil:
			return ExistingResult{}, fmt.Errorf("could not remove the stored secret %s: %w", n, err)
		case done:
			removed = append(removed, n)
		default:
			left = append(left, n)
		}
	}
	if len(removed) > 0 {
		c.Prompter.Say("Removed the stored secrets: " + strings.Join(removed, ", ") + ".")
	}
	if len(left) > 0 {
		c.Prompter.Say("Left in place, because flowcli does not own them: " + strings.Join(left, ", ") + ".")
	}
	if keepData {
		s.ResetKeeping(databaseSecrets...)
		c.Prompter.Say("Kept the database password and the security key, so the database keeps working.")
	} else {
		s.Reset()
	}
	if err := s.Save(); err != nil {
		return ExistingResult{}, err
	}
	c.Prompter.Say("Done. Setting up again from the start.")
	return ExistingResult{Proceed: true, Reset: true}, nil
}

func secretNames(c *steps.Context) []string {
	names := make([]string, 0, len(c.State.Secrets))
	for n := range c.State.Secrets {
		names = append(names, n)
	}
	sort.Strings(names)
	return names
}

// existingDocker asks Docker what an earlier installation left. Without a Docker installation nothing was left.
func existingDocker(c *steps.Context) docker.Existing {
	if c.Env.Compose == nil {
		return docker.Existing{}
	}
	e, _ := c.Env.Compose.Existing()
	return e
}

// existingLocal asks what an earlier installation of programs left in flowcli's folder.
func existingLocal(c *steps.Context) docker.Existing {
	if c.Env.Local == nil {
		return docker.Existing{}
	}
	e, _ := c.Env.Local.Existing()
	return e
}

// existingKube asks minikube what an earlier installation left. Without minikube, kubectl or Helm nothing was left.
func existingKube(c *steps.Context) docker.Existing {
	if c.Env.Kube == nil {
		return docker.Existing{}
	}
	e, _ := c.Env.Kube.Existing()
	return e
}

func joinVolumes(a, b string) string {
	switch {
	case a != "" && b != "":
		return a + " and " + b
	case a != "":
		return a
	}
	return b
}
