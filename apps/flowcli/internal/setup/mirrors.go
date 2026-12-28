package setup

import (
	"fmt"
	"net/url"
	"strings"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
)

// ---- 4. the company's own download sites ---------------------------------------------------------------------------------------

type mirrorsStep struct{ cat *catalog.Catalog }

func (mirrorsStep) ID() string    { return "mirrors" }
func (mirrorsStep) Title() string { return "Approved download sites" }
func (mirrorsStep) Applies(s *state.State) bool {
	t := s.Str("target")
	return t == "docker" || t == "minikube"
}
func (m mirrorsStep) Run(c *steps.Context) error {
	version := c.State.Str("version.source")
	if version == "" {
		version = "release"
	}
	use, err := c.Prompter.Confirm(prompt.Question{
		ID: "mirrors.use", Title: "Does your company require its own download sites for images and packages?",
		Help: "An internal registry, Artifactory or Nexus. Answer no to use the public ones: Docker Hub, ghcr.io, Maven Central, npm and PyPI.",
	})
	if err != nil {
		return err
	}
	c.State.Set("mirrors.use", use)
	if !use {
		return nil
	}

	groups := m.cat.Mirrors.For(version, c.State.Str("target"))
	var opts []prompt.Option
	for _, g := range groups {
		opts = append(opts, prompt.Option{Value: g.ID, Label: g.Name})
	}
	chosen, err := c.Prompter.MultiSelect(prompt.Question{
		ID: "mirrors.groups", Title: "What does it replace?", Options: opts,
		Help: "Leave a question empty to keep the public site for that one.",
	})
	if err != nil {
		return err
	}
	for _, g := range groups {
		if !inList(chosen, g.ID) {
			continue
		}
		for _, f := range g.Fields {
			key := "mirrors." + f.ID
			if f.Env != "" {
				key = "mirrors." + f.Env
			}
			v, err := c.Prompter.Input(prompt.Question{ID: key, Title: f.Prompt, Help: f.Help, Validate: validateMirror(f)})
			if err != nil {
				return err
			}
			v = strings.TrimSpace(v)
			if v == "" {
				delete(c.State.Answers, key) // an earlier answer, now cleared: back to the public site
				continue
			}
			c.State.Set(key, v)
		}
	}
	return nil
}

func validateMirror(f catalog.MirrorField) func(string) error {
	return func(v string) error {
		v = strings.TrimSpace(v)
		if v == "" {
			return nil
		}
		if strings.ContainsAny(v, " \t\r\n") {
			return fmt.Errorf("no spaces are allowed here")
		}
		if f.Kind == "url" {
			u, err := url.Parse(v)
			if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
				return fmt.Errorf("give a full address such as https://artifactory.example.com/maven")
			}
		}
		if f.Kind == "registry" && strings.Contains(v, "://") {
			return fmt.Errorf("give the registry path without https://, like artifactory.example.com/docker/flowark")
		}
		return nil
	}
}
