// Package cli defines the flowcli commands.
package cli

import (
	"fmt"
	"io"
	"os"
	"sort"
	"strings"

	"github.com/spf13/cobra"
	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prereq"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/releases"
	"github.com/tatharoy/flowark/apps/flowcli/internal/setup"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/tatharoy/flowark/apps/flowcli/internal/webfront"
	"gopkg.in/yaml.v3"
)

// Deps is everything the commands use from the outside, so tests can replace the terminal, the machine and the files.
type Deps struct {
	Out       io.Writer
	StatePath string
	Version   string
	// Prompter returns the prompter for a run; nil means the terminal. A saved answers file replaces it.
	Prompter func() prompt.Prompter
	// Env returns the machine setup runs on.
	Env func() steps.Env
}

// env is the machine, with flowcli's own version.
func (d Deps) env() steps.Env {
	e := d.Env()
	e.Version = d.Version
	return e
}

// NewRoot builds the command tree.
func NewRoot(d Deps) *cobra.Command {
	if d.Out == nil {
		d.Out = os.Stdout
	}
	root := &cobra.Command{
		Use:           "flowcli",
		Short:         "Set up and run Flowark step by step",
		Long:          "flowcli guides you through setting up Flowark: it checks what is needed, asks a few questions, and keeps your answers so you can stop and continue later.",
		SilenceUsage:  true,
		SilenceErrors: true,
	}
	root.SetOut(d.Out)
	root.SetErr(d.Out)
	root.AddCommand(webFrontCmd(), setupCmd(d), startCmd(d), stopCmd(d), statusCmd(d), logsCmd(d), secretCmd(d), doctorCmd(d), configCmd(d), versionCmd(d))
	return root
}

func setupCmd(d Deps) *cobra.Command {
	var restart bool
	var answers string
	cmd := &cobra.Command{
		Use:   "setup",
		Short: "Set up Flowark step by step",
		Long: "Asks how you want to run Flowark, checks and installs what it needs, and collects the settings.\n" +
			"Your answers are saved, so you can stop at any time and run setup again to continue where you left off.",
		Args: cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			cat, err := catalog.Load()
			if err != nil {
				return err
			}
			st, err := state.Load(d.StatePath)
			if err != nil {
				return err
			}
			var p prompt.Prompter = prompt.Terminal{Out: d.Out}
			if d.Prompter != nil {
				p = d.Prompter()
			}
			if answers != "" {
				scripted, err := loadAnswers(answers)
				if err != nil {
					return err
				}
				scripted.Out = d.Out
				p = scripted
			}
			for _, line := range Banner(cat.Home) {
				p.Say(line)
			}
			engine := &steps.Engine{Steps: setup.Steps(cat), Announce: func(n, total int, title string) {
				p.Say(fmt.Sprintf("\nStep %d of %d: %s", n, total, title))
			}}

			// An earlier setup on this machine (answers, containers, database data, secrets): keep it, or delete it and start again.
			existing, err := setup.HandleExisting(&steps.Context{State: st, Prompter: p, Env: d.env()}, restart)
			if err != nil {
				if err == prompt.ErrAborted {
					return nil
				}
				return err
			}
			if !existing.Proceed {
				return nil
			}

			if existing.Reset {
				// the earlier setup was deleted just now: the answers are already forgotten
			} else if restart {
				st = freshState(st)
			} else if next, _ := engine.NextStep(st); len(st.Done) > 0 {
				if next == "" {
					p.Say("Setup is complete. Run flowcli setup --restart to answer the questions again.")
					return nil
				}
				choice, err := p.Select(prompt.Question{
					ID: "setup.resume", Title: fmt.Sprintf("You stopped at: %s", engine.Title(next)),
					Options: []prompt.Option{
						{Value: "continue", Label: "Continue from there"},
						{Value: "restart", Label: "Start over (forget the answers)"},
					},
				})
				if err != nil {
					if err == prompt.ErrAborted {
						return nil
					}
					return err
				}
				if choice == "restart" {
					st = freshState(st)
				}
			}

			ctx := &steps.Context{State: st, Prompter: p, Env: d.env()}
			err = engine.Run(ctx)
			if err == steps.ErrPaused {
				p.Say("\nStopped. Your answers are saved: run flowcli setup to continue where you left off.")
				return nil
			}
			return err
		},
	}
	cmd.Flags().BoolVar(&restart, "restart", false, "forget the saved answers and start from the first question")
	cmd.Flags().StringVar(&answers, "answers", "", "answer the questions from a YAML file instead of asking")
	_ = cmd.Flags().MarkHidden("answers")
	return cmd
}

func freshState(s *state.State) *state.State {
	s.Reset()
	return s
}

func loadAnswers(path string) (*prompt.Scripted, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	m := map[string]any{}
	if err := yaml.Unmarshal(data, &m); err != nil {
		return nil, fmt.Errorf("%s is not valid YAML: %w", path, err)
	}
	return &prompt.Scripted{Answers: m}, nil
}

// running is what the stop, status and logs commands need from the installation of the chosen target.
type running interface {
	Stop() error
	Status() (string, error)
	Logs(service string) error
}

// runContext loads the saved setup for the commands that run Flowark and the installation of its target (Docker Compose or minikube),
// and says so when there is nothing to run yet.
func runContext(d Deps) (*steps.Context, running, error) {
	st, err := state.Load(d.StatePath)
	if err != nil {
		return nil, nil, err
	}
	env := d.env()
	fromSource := st.Str("version.source") == "source"
	var p prompt.Prompter = prompt.Terminal{Out: d.Out}
	if d.Prompter != nil {
		p = d.Prompter()
	}
	ctx := &steps.Context{State: st, Prompter: p, Env: env}
	switch st.Str("target") {
	case "docker":
		if env.Compose == nil {
			return nil, nil, fmt.Errorf("Docker Compose is not available in this build")
		}
		if fromSource {
			env.Compose.SetSource(st.Str("version.sourcepath"))
		}
		env.Compose.Use(fromSource)
		return ctx, env.Compose, nil
	case "minikube":
		if env.Kube == nil {
			return nil, nil, fmt.Errorf("minikube is not available in this build")
		}
		if fromSource {
			env.Kube.SetSource(st.Str("version.sourcepath"))
		}
		env.Kube.Use(fromSource)
		return ctx, env.Kube, nil
	case "processes":
		if env.Local == nil {
			return nil, nil, fmt.Errorf("running as programs is not available in this build")
		}
		env.Local.SetSource(st.Str("version.sourcepath"))
		return ctx, env.Local, nil
	}
	return nil, nil, fmt.Errorf("nothing to run yet: flowcli can start Flowark as programs, with Docker Compose or in minikube, so run flowcli setup and choose one first")
}

func startCmd(d Deps) *cobra.Command {
	var build bool
	var version string
	cmd := &cobra.Command{
		Use:   "start",
		Short: "Start Flowark (and apply changes, like a key you added)",
		Long: "Writes the settings from your setup, pulls or builds the images if needed, starts Flowark (as programs, with Docker Compose or in minikube), and waits until it answers.\n" +
			"Run it again after adding a key with flowcli secret set, so Flowark picks it up.\n" +
			"Flowark run as programs from a release: --version 1.2.3 (or latest) downloads that release and runs it, with the same data.",
		Args: cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			ctx, _, err := runContext(d)
			if err != nil {
				return err
			}
			cat, err := catalog.Load()
			if err != nil {
				return err
			}
			if version != "" {
				if ctx.State.Str("target") != "processes" || ctx.State.Str("version.source") == "source" {
					return fmt.Errorf("--version is for Flowark run as programs from a release")
				}
				v := strings.TrimPrefix(version, "v")
				if v != "latest" && !releases.ValidVersion(v) {
					return fmt.Errorf("%q is not a version like 1.2.3, or latest", version)
				}
				ctx.State.Set("version.release", v) // saved only when the start succeeds
			}
			start := setup.Start
			if build {
				if ctx.State.Str("target") != "processes" {
					return fmt.Errorf("--build is for Flowark run as programs: the other ways build or pull on every start")
				}
				start = func(c *steps.Context, cat *catalog.Catalog) error { return setup.StartProcesses(c, cat, true) }
			}
			if err := start(ctx, cat); err != nil {
				return err
			}
			return ctx.State.Save()
		},
	}
	cmd.Flags().BoolVar(&build, "build", false, "build again from the source code, or install the release again (Flowark run as programs)")
	cmd.Flags().StringVar(&version, "version", "", "run another release, like 1.2.3 or latest (Flowark run as programs)")
	return cmd
}

func stopCmd(d Deps) *cobra.Command {
	return &cobra.Command{
		Use:   "stop",
		Short: "Stop Flowark and keep its data",
		Args:  cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			_, run, err := runContext(d)
			if err != nil {
				return err
			}
			if err := run.Stop(); err != nil {
				return err
			}
			fmt.Fprintln(d.Out, "Flowark is stopped. Its data is kept: flowcli start brings it back.")
			return nil
		},
	}
}

func statusCmd(d Deps) *cobra.Command {
	return &cobra.Command{
		Use:   "status",
		Short: "Show what is running",
		Args:  cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			_, run, err := runContext(d)
			if err != nil {
				return err
			}
			out, err := run.Status()
			fmt.Fprint(d.Out, out)
			return err
		},
	}
}

func logsCmd(d Deps) *cobra.Command {
	return &cobra.Command{
		Use:   "logs [service]",
		Short: "Show the end of the logs (service: api, web or agent; with Docker also db)",
		Args:  cobra.MaximumNArgs(1),
		RunE: func(cmd *cobra.Command, args []string) error {
			_, run, err := runContext(d)
			if err != nil {
				return err
			}
			service := ""
			if len(args) == 1 {
				service = args[0]
			}
			return run.Logs(service)
		},
	}
}

func secretCmd(d Deps) *cobra.Command {
	secret := &cobra.Command{Use: "secret", Short: "Add the passwords and keys Flowark needs"}
	secret.AddCommand(&cobra.Command{
		Use:   "set NAME",
		Short: "Add one secret to the keychain (you paste the value; it is not shown)",
		Long: "Stores the value of one of the secrets your setup needs (flowcli doctor lists them), in the place you chose in setup.\n" +
			"The value is asked for here, hidden, and goes straight into the store: it is never printed or saved in flowcli's own files.",
		Args: cobra.ExactArgs(1),
		RunE: func(cmd *cobra.Command, args []string) error {
			name := args[0]
			st, err := state.Load(d.StatePath)
			if err != nil {
				return err
			}
			if _, known := st.Secrets[name]; !known {
				return fmt.Errorf("%s is not a secret your setup needs yet: run flowcli doctor to see the list. If it belongs to a tool you want AI Assist to read (Dynatrace, Datadog, Splunk), run flowcli setup --restart first and tick that tool", name)
			}
			var p prompt.Prompter = prompt.Terminal{Out: d.Out}
			if d.Prompter != nil {
				p = d.Prompter()
			}
			value, err := p.Password(prompt.Question{ID: "secret.value", Title: "Value of " + name + " (it is not shown)"})
			if err != nil {
				if err == prompt.ErrAborted {
					return nil
				}
				return err
			}
			if strings.TrimSpace(value) == "" {
				return fmt.Errorf("no value given")
			}
			ctx := &steps.Context{State: st, Prompter: p, Env: d.Env()}
			if err := setup.StoreValue(ctx, name, value); err != nil {
				return err
			}
			if err := st.Save(); err != nil {
				return err
			}
			fmt.Fprintf(d.Out, "Stored %s in %s.\n", name, st.Str("secrets.store"))
			return nil
		},
	})
	return secret
}

func doctorCmd(d Deps) *cobra.Command {
	return &cobra.Command{
		Use:   "doctor",
		Short: "Check what Flowark needs on this machine",
		Long:  "Looks for Java, uv, Node, Docker, kubectl, Helm and minikube and says which are ready, and shows how far setup got.",
		Args:  cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			env := d.Env()
			fmt.Fprintln(d.Out, "Tools:")
			for _, id := range prereq.All {
				s := env.Tools.Check(id)
				mark, text := "missing", s.Detail
				switch {
				case s.OK:
					mark, text = "ok     ", s.Version
				case s.Found:
					mark = "problem"
				}
				fmt.Fprintf(d.Out, "  %-8s %-34s %s\n", mark, env.Tools.Name(id), text)
			}
			st, err := state.Load(d.StatePath)
			if err != nil {
				return err
			}
			fmt.Fprintf(d.Out, "\nSetup: %d step(s) done (%s)\n", len(st.Done), d.StatePath)
			if len(st.Secrets) > 0 {
				fmt.Fprintln(d.Out, "\nSecrets:")
				ctx := &steps.Context{State: st, Env: env}
				for _, s := range setup.Secrets(ctx) {
					if s.Present {
						fmt.Fprintf(d.Out, "  %-20s %s\n", s.Label(), s.Name)
					} else {
						fmt.Fprintf(d.Out, "  %-20s %s   (flowcli secret set %s)\n", s.Label(), s.Name, s.Name)
					}
				}
			}
			return nil
		},
	}
}

func configCmd(d Deps) *cobra.Command {
	cfg := &cobra.Command{Use: "config", Short: "Look at your saved setup"}
	cfg.AddCommand(&cobra.Command{
		Use:   "show",
		Short: "Show the saved answers (secrets are only references)",
		Args:  cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			st, err := state.Load(d.StatePath)
			if err != nil {
				return err
			}
			keys := make([]string, 0, len(st.Answers))
			for k := range st.Answers {
				keys = append(keys, k)
			}
			sort.Strings(keys)
			fmt.Fprintln(d.Out, "Answers:")
			for _, k := range keys {
				fmt.Fprintf(d.Out, "  %s: %v\n", k, st.Answers[k])
			}
			fmt.Fprintln(d.Out, "Secrets (references only):")
			names := make([]string, 0, len(st.Secrets))
			for k := range st.Secrets {
				names = append(names, k)
			}
			sort.Strings(names)
			for _, k := range names {
				fmt.Fprintf(d.Out, "  %s -> %s\n", k, st.Secrets[k])
			}
			return nil
		},
	})
	return cfg
}

// webFrontCmd is what flowcli runs in the background to serve the web app when Flowark runs as programs.
func webFrontCmd() *cobra.Command {
	var port int
	var dir, api string
	var hosts []string
	cmd := &cobra.Command{
		Use:    "web-front",
		Hidden: true,
		Args:   cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			h, err := webfront.Handler(dir, api, hosts)
			if err != nil {
				return err
			}
			return webfront.Serve(port, h)
		},
	}
	cmd.Flags().IntVar(&port, "port", 5173, "the port to listen on, on this machine only")
	cmd.Flags().StringVar(&dir, "dir", "", "the folder of the built web app")
	cmd.Flags().StringVar(&api, "api", "http://127.0.0.1:8080", "where the API answers")
	cmd.Flags().StringArrayVar(&hosts, "host", nil, "another name the web app answers to")
	return cmd
}

func versionCmd(d Deps) *cobra.Command {
	return &cobra.Command{
		Use:   "version",
		Short: "Show the flowcli version",
		Args:  cobra.NoArgs,
		Run: func(cmd *cobra.Command, args []string) {
			fmt.Fprintln(d.Out, "flowcli", d.Version)
		},
	}
}
