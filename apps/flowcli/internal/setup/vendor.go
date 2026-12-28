package setup

import (
	"fmt"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
)

// vendorStep sets up the command line tools the agent reads with. The agent's container image brings them; run as programs,
// flowcli finds them or, with a yes, downloads the pinned release.
type vendorStep struct{ cat *catalog.Catalog }

func (vendorStep) ID() string    { return "vendortools" }
func (vendorStep) Title() string { return "Tools AI Assist reads with" }
func (vendorStep) Applies(s *state.State) bool {
	if s.Str("target") != "processes" || !s.Bool("ai.enabled") {
		return false
	}
	for _, id := range s.List("ai.tools") {
		if id == "dynatrace" || id == "datadog" || id == "splunk" {
			return true
		}
	}
	return false
}

func (v vendorStep) Run(c *steps.Context) error {
	chosen := c.State.List("ai.tools")
	if inList(chosen, "splunk") {
		c.Prompter.Say("flowcli does not set up splunkctl (Splunk). AI Assist reads Splunk only when splunkctl is on your PATH; the links work either way.")
	}
	clis := c.Env.CLIs
	if clis == nil {
		return nil
	}
	for _, t := range v.cat.CLITools {
		if !inList(chosen, t.Tool) {
			continue
		}
		tool, _ := v.cat.Tool(t.Tool)
		without := fmt.Sprintf("Flowark runs without it, but AI Assist cannot read %s: the links still work.", tool.Name)
		if _, version, ok := clis.Find(t.ID); ok {
			c.Prompter.Say(fmt.Sprintf("%s: found (%s).", t.ID, version))
			continue
		}
		version, ok := clis.Pinned(t.ID)
		if !ok {
			c.Prompter.Say(t.ID + " is not published for this machine. " + without)
			continue
		}
		yes, err := c.Prompter.Confirm(prompt.Question{
			ID:    "tools.install." + t.ID,
			Title: fmt.Sprintf("May I download %s %s (the tool that reads %s)?", t.ID, version, tool.Name),
			Help:  "From its GitHub release into " + clis.Directory() + "; it is used only when its SHA-256 checksum matches.",
		})
		if err != nil {
			return err
		}
		if !yes {
			c.Prompter.Say(without)
			continue
		}
		path, err := clis.Install(t.ID)
		if err != nil {
			c.Prompter.Say("The download failed: " + err.Error())
			c.Prompter.Say(without)
			continue
		}
		c.Prompter.Say(fmt.Sprintf("%s: installed (%s).", t.ID, path))
	}
	return nil
}
