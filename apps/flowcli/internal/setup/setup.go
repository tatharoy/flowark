// Package setup holds the steps of `flowcli setup`, in the order the person meets them. Each step asks, does its part,
// and saves; the step engine (package steps) runs them and resumes after an interruption.
package setup

import (
	"crypto/rand"
	"encoding/hex"
	"fmt"
	"net"
	"net/url"
	"path/filepath"
	"sort"
	"strings"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/releases"
	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
)

// Steps returns the steps of setup.
func Steps(cat *catalog.Catalog) []steps.Step {
	return []steps.Step{
		targetStep{cat},
		prereqStep{cat: cat, id: "prerequisites", title: "Check what Flowark needs", ai: false},
		versionStep{cat},
		mirrorsStep{cat},
		secretsStep{},
		databaseStep{cat},
		securityStep{cat},
		aiStep{cat},
		prereqStep{cat: cat, id: "prerequisites-ai", title: "Check what AI Assist needs", ai: true},
		vendorStep{cat},
		finishStep{cat},
		installStep{cat},
	}
}

// ---- 1. where to run -----------------------------------------------------------------------------------------------

type targetStep struct{ cat *catalog.Catalog }

func (targetStep) ID() string                { return "target" }
func (targetStep) Title() string             { return "Where do you want to run Flowark?" }
func (targetStep) Applies(*state.State) bool { return true }
func (t targetStep) Run(c *steps.Context) error {
	var places []prompt.Option
	for _, p := range t.cat.Places {
		places = append(places, prompt.Option{Value: p.ID, Label: p.Name})
	}
	place, err := c.Prompter.Select(prompt.Question{ID: "target.where", Title: "Where do you want to run Flowark?", Options: places,
		Default: remembered(places, c.State.Str("target.where"), "local")})
	if err != nil {
		return err
	}
	c.State.Set("target.where", place) // remembered at once, so "back" from the next question preselects it
	var opts []prompt.Option
	for _, tg := range t.cat.TargetsIn(place) {
		opts = append(opts, prompt.Option{Value: tg.ID, Label: tg.Name, Disabled: !tg.Available})
	}
	title := "How do you want to run it on this machine?"
	if place == "cloud" {
		title = "Which one?"
	}
	v, err := c.Prompter.Select(prompt.Question{ID: "target", Title: title, Options: opts, Default: remembered(opts, c.State.Str("target"), "")})
	if err != nil {
		return err
	}
	c.State.Set("target.where", place)
	c.State.Set("target", v)
	return nil
}

// ---- 2 and 7. prerequisites ----------------------------------------------------------------------------------------

type prereqStep struct {
	cat   *catalog.Catalog
	id    string
	title string
	ai    bool // the second check, after the AI Assist questions
}

func (p prereqStep) ID() string    { return p.id }
func (p prereqStep) Title() string { return p.title }
func (p prereqStep) Applies(s *state.State) bool {
	return !p.ai || s.Bool("ai.enabled")
}

func (p prereqStep) required(s *state.State) []string {
	tg, ok := p.cat.Target(s.Str("target"))
	if !ok {
		return nil
	}
	if p.ai {
		if tg.ID == "processes" {
			return tg.NeedsAI
		}
		return nil // in containers the agent brings its own Python
	}
	need := append([]string{}, tg.Needs...)
	if s.Str("version.source") == "source" || tg.SourceOnly {
		need = append(need, tg.NeedsSource...)
	}
	return need
}

func (p prereqStep) Run(c *steps.Context) error {
	for _, id := range p.required(c.State) {
		if err := ensureTool(c, id); err != nil {
			return err
		}
	}
	return nil
}

// ensureTool checks a tool and, when it is missing, offers to install it, until it works or the person moves on.
func ensureTool(c *steps.Context, id string) error {
	tools := c.Env.Tools
	for {
		st := tools.Check(id)
		if st.OK {
			if st.Version != "" {
				c.Prompter.Say(fmt.Sprintf("%s: found (%s).", tools.Name(id), st.Version))
			}
			return nil
		}
		c.Prompter.Say(st.Detail)
		if !st.Found || st.Outdated {
			if v := tools.Available(id); v != "" {
				c.Prompter.Say("Homebrew has " + v + ".")
			}
			if cmd, note, ok := tools.InstallCommand(id); ok {
				line := strings.Join(cmd, " ")
				if note != "" {
					line += "  (" + note + ")"
				}
				c.Prompter.Say("I can install it with this command: " + line)
				yes, err := c.Prompter.Confirm(prompt.Question{ID: "prereq.install." + id, Title: fmt.Sprintf("May I install %s?", tools.Name(id))})
				if err != nil {
					return err
				}
				if yes {
					if err := tools.Install(cmd); err != nil {
						c.Prompter.Say("The installation failed: " + err.Error() + ". The lines above say why. You can also run the command yourself in another terminal, then choose Check again.")
					} else if tools.Check(id).OK {
						continue
					} else if now := tools.Check(id); now.Found {
						c.Prompter.Say("The installation finished, but there is one more thing to do. " + now.Detail)
					} else {
						c.Prompter.Say("It was installed, but this window cannot see it yet. Open a new terminal and run flowcli setup again: your answers are saved and setup continues here.")
					}
				}
			} else {
				c.Prompter.Say(note)
			}
		}
		choice, err := c.Prompter.Select(prompt.Question{
			ID: "prereq.again." + id, Title: "What now?",
			Options: []prompt.Option{
				{Value: "recheck", Label: "Check again"},
				{Value: "skip", Label: "Continue without it"},
				{Value: "quit", Label: "Stop here (setup continues where it stopped next time)"},
			},
		})
		if err != nil {
			return err
		}
		switch choice {
		case "skip":
			c.Prompter.Say("Continuing without " + tools.Name(id) + ".")
			return nil
		case "quit":
			return prompt.ErrAborted
		}
	}
}

// ---- 3. version ----------------------------------------------------------------------------------------------------

type versionStep struct{ cat *catalog.Catalog }

func (versionStep) ID() string                { return "version" }
func (versionStep) Title() string             { return "Which version?" }
func (versionStep) Applies(*state.State) bool { return true }
func (v versionStep) Run(c *steps.Context) error {
	r := v.cat.Release
	tg, _ := v.cat.Target(c.State.Str("target"))
	if tg.SourceOnly {
		c.Prompter.Say("There is no ready-made download for this way of running Flowark yet, so flowcli builds it from its source code: you need a checkout of the repository.")
	} else if c.State.Str("target") == "processes" {
		c.Prompter.Say("A release is downloaded from " + releaseSource(c, v.cat) + " (the API program, the web app and the agent), and every file is checked against its SHA256SUMS before it is used. It needs Java 21 to run, and no Node.")
		if c.Env.Get("FLOWCLI_BASE_URL") == "" {
			c.Prompter.Say("While the repository is private, set GITHUB_TOKEN (or GH_TOKEN) in your environment first.")
		}
	} else if c.State.Str("target") == "docker" || c.State.Str("target") == "minikube" {
		c.Prompter.Say("The latest release is a set of ready-made container images, pulled from " + strings.Join(r.ImageNames(), ", ") + ".")
	} else {
		c.Prompter.Say("The latest release is downloaded from " + r.AssetsURL + " (" + r.AssetsWhat + "). flowcli checks every file against the checksums before it uses it.")
	}
	versions := []prompt.Option{
		{Value: "release", Label: "The latest release"},
		{Value: "source", Label: "Build it from source"},
	}
	fallback := "release"
	if tg.SourceOnly {
		versions[0] = prompt.Option{Value: "release", Label: "The latest release (not available yet)", Disabled: true}
		fallback = "source"
	} else {
		c.Prompter.Say("Or build it yourself from the Flowark source code: you will be asked where it is.")
	}
	choice, err := c.Prompter.Select(prompt.Question{
		ID: "version", Title: "Which version of Flowark?", Options: versions,
		Default: remembered(versions, c.State.Str("version.source"), fallback),
	})
	if err != nil {
		return err
	}
	c.State.Set("version.source", choice)
	if choice != "source" {
		delete(c.State.Answers, "version.sourcepath") // an earlier source folder no longer matters
		if tg.ID == "processes" {
			return askReleaseVersion(c)
		}
		return nil
	}
	delete(c.State.Answers, "version.release")
	delete(c.State.Answers, "version.baseurl")
	if tg.ID == "processes" { // building needs more than running: not checked before the choice was known
		for _, id := range tg.NeedsSource {
			if err := ensureTool(c, id); err != nil {
				return err
			}
		}
	}
	return askSourcePath(c)
}

// askSourcePath asks where the Flowark source code is: the folder with docker-compose.yml. The folder found from where flowcli was
// started is suggested, and an earlier answer is preselected after going back.
func askSourcePath(c *steps.Context) error {
	def := c.State.Str("version.sourcepath")
	if def == "" && c.Env.SourceGuess != nil {
		def = c.Env.SourceGuess()
	}
	path, err := c.Prompter.Input(prompt.Question{
		ID: "version.sourcepath", Title: "Where is the Flowark source code?",
		Help:    "The folder with docker-compose.yml and settings.gradle, for example a checkout of the repository.",
		Default: def,
		Validate: func(v string) error {
			v = strings.TrimSpace(v)
			if v == "" {
				return fmt.Errorf("give the folder of the Flowark source code")
			}
			if c.Env.HasFile == nil {
				return nil
			}
			for _, f := range []string{"docker-compose.yml", "settings.gradle"} {
				if !c.Env.HasFile(filepath.Join(v, f)) {
					return fmt.Errorf("%s was not found in %s: this is not the Flowark source folder", f, v)
				}
			}
			return nil
		},
	})
	if err != nil {
		return err
	}
	c.State.Set("version.sourcepath", filepath.Clean(strings.TrimSpace(path)))
	return nil
}

// FindSource looks for the Flowark source folder from start and upwards, the way git finds its root. "" when there is none.
func FindSource(start string, has func(path string) bool) string {
	dir := filepath.Clean(start)
	for {
		if has(filepath.Join(dir, "docker-compose.yml")) && has(filepath.Join(dir, "settings.gradle")) {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			return ""
		}
		dir = parent
	}
}

// releaseSource names where the release files come from.
func releaseSource(c *steps.Context, cat *catalog.Catalog) string {
	if base := c.Env.Get("FLOWCLI_BASE_URL"); base != "" {
		return "your folder in FLOWCLI_BASE_URL"
	}
	return strings.TrimSuffix(cat.Release.AssetsURL, "/latest")
}

const latest = "latest"

// ownRelease is flowcli's version when it is one that was released, else "latest".
func ownRelease(c *steps.Context) string {
	if releases.IsRelease(c.Env.Version) {
		return c.Env.Version
	}
	return latest
}

// askReleaseVersion asks which release the programs run. FLOWCLI_VERSION, an earlier answer and flowcli's own version are
// suggested, in that order. A mirror folder (FLOWCLI_BASE_URL) is remembered for later starts.
func askReleaseVersion(c *steps.Context) error {
	def := c.State.Str("version.release")
	if v := c.Env.Get("FLOWCLI_VERSION"); v != "" {
		def = strings.TrimPrefix(v, "v")
	}
	if def == "" {
		def = ownRelease(c)
	}
	base := c.Env.Get("FLOWCLI_BASE_URL")
	check := func(v string) error {
		v = strings.TrimPrefix(strings.TrimSpace(v), "v")
		if v == "" {
			v = def
		}
		if v == latest && base != "" {
			return fmt.Errorf("with a download folder (FLOWCLI_BASE_URL), give the version number, like 1.2.3")
		}
		if v != latest && !releases.ValidVersion(v) {
			return fmt.Errorf("give a version like 1.2.3, or latest")
		}
		return nil
	}
	v, err := c.Prompter.Input(prompt.Question{
		ID: "version.release", Title: "Which release? (a version number, or latest)", Default: def, Validate: check,
	})
	if err != nil {
		return err
	}
	if v = strings.TrimPrefix(strings.TrimSpace(v), "v"); v == "" {
		v = def
	}
	c.State.Set("version.release", v)
	delete(c.State.Answers, "version.baseurl")
	// an address with a login in it is not written down: it stays in the environment only
	if u, err := url.Parse(base); base != "" && err == nil && u.User == nil {
		c.State.Set("version.baseurl", base)
	}
	return nil
}

// ---- 4. where secrets live -----------------------------------------------------------------------------------------

type secretsStep struct{}

func (secretsStep) ID() string                { return "secrets" }
func (secretsStep) Title() string             { return "Where should passwords and keys be kept?" }
func (secretsStep) Applies(*state.State) bool { return true }
func (secretsStep) Run(c *steps.Context) error {
	opts := []prompt.Option{
		{Value: "keychain", Label: "The operating system's keychain (recommended)"},
		{Value: "envfile", Label: "A private .env file"},
	}
	// HashiCorp Vault only makes sense for people who already run one, which shows as VAULT_ADDR in their environment.
	if c.Env.Get("VAULT_ADDR") != "" {
		opts = append(opts, prompt.Option{Value: "vault", Label: "HashiCorp Vault (found at " + c.Env.Get("VAULT_ADDR") + ")"})
	}
	v, err := c.Prompter.Select(prompt.Question{
		ID: "secrets.store", Title: "Where should passwords and keys be kept?",
		Help: "flowcli never writes a secret into its own files or into application.yaml: it keeps only a label that says where the secret is. " +
			"The keychain (Windows Credential Manager, macOS Keychain, the Linux keyring) belongs to your own user and needs no administrator rights. " +
			"Choose the .env file if your company locks the keychain or you prefer one private file.",
		Options: opts, Default: remembered(opts, c.State.Str("secrets.store"), "keychain"),
	})
	if err != nil {
		return err
	}
	c.State.Set("secrets.store", v)
	return nil
}

func envPath(c *steps.Context) string {
	if p := c.Env.EnvFile.Path; p != "" {
		return p
	}
	return filepath.Join(state.Home(), "flowark.env")
}

// needSecret registers a secret the person has to add and tells them how. flowcli never asks for the value here: they add
// it themselves, so it never passes through a long setup conversation or a screen recording.
func needSecret(c *steps.Context, f catalog.Field) error {
	store := c.State.Str("secrets.store")
	c.State.Set("secretnote."+f.Env, f.Prompt)
	if store == "vault" {
		ref, err := c.Prompter.Input(prompt.Question{
			ID: "secret." + f.Env, Title: f.Prompt + ": where is it in Vault? (like vault:secret/flowark/name#field)",
			Validate: func(s string) error {
				if _, _, err := secrets.Parse(s); err != nil {
					return err
				}
				if secrets.LooksLikeSecret(s) {
					return fmt.Errorf("that looks like the secret itself: give its Vault path instead")
				}
				return nil
			},
		})
		if err != nil {
			return err
		}
		return c.State.SetSecretRef(f.Env, ref)
	}
	if store == "envfile" {
		if err := c.State.SetSecretRef(f.Env, "env:"+f.Env); err != nil {
			return err
		}
		if c.Env.Get(f.Env) != "" {
			c.Prompter.Say(fmt.Sprintf("%q: the environment variable %s is set, and flowcli uses it. Keep it set when you run flowcli start.", f.Prompt, f.Env))
			return nil
		}
		c.Prompter.Say(fmt.Sprintf("Add %q to your private .env file (no administrator rights needed):", f.Prompt))
		c.Prompter.Say("    " + envPath(c))
		c.Prompter.Say("  with this line, no quotes and no spaces:   " + f.Env + "=<paste it here>")
		c.Prompter.Say("  Step by step: " + secretsDocs())
		c.Prompter.Say("  (Or, with a hidden prompt: flowcli secret set " + f.Env + ")")
		return nil
	}
	if err := c.State.SetSecretRef(f.Env, "keychain:"+secrets.ServiceName+"/"+f.Env); err != nil {
		return err
	}
	c.Prompter.Say(fmt.Sprintf("Add %q to %s under the name %s (it is your own store: no administrator rights needed).", f.Prompt, keychainName(c.Env.GOOS), f.Env))
	c.Prompter.Say("  Step by step: " + secretsDocs())
	c.Prompter.Say("  (Or, with a hidden prompt: flowcli secret set " + f.Env + ")")
	return nil
}

// secretsDocs is the documentation page that explains how to add a secret to the .env file or the system's secret store.
func secretsDocs() string {
	cat, err := catalog.Load()
	if err != nil || cat.Release.DocsURL == "" {
		return "the documentation page \"Add your keys and tokens\""
	}
	return strings.TrimRight(cat.Release.DocsURL, "/") + "/add-secrets.html"
}

func keychainName(goos string) string {
	switch goos {
	case "windows":
		return "Windows Credential Manager"
	case "darwin":
		return "the macOS Keychain"
	}
	return "the system keyring (Secret Service)"
}

// StoreValue puts a value the person gave (for `flowcli secret set`) or one flowcli generated into the chosen store and
// saves its reference. The value is never printed.
func StoreValue(c *steps.Context, name, value string) error {
	var ref secrets.Ref
	var err error
	switch c.State.Str("secrets.store") {
	case "envfile":
		ref, err = (secrets.EnvFileStore{Path: envPath(c)}).Put(name, value)
	case "vault":
		return fmt.Errorf("%s lives in Vault: add it there, flowcli only reads it", name)
	default: // keychain
		ref, err = c.Env.Keychain.Put(name, value)
	}
	if err != nil {
		return err
	}
	return c.State.SetSecretRef(name, string(ref))
}

// keepGenerated stores a value flowcli made itself. When the person's own secrets live in Vault, which flowcli only reads,
// generated ones go to the keychain.
func keepGenerated(c *steps.Context, name, value string) error {
	c.State.Set("secretgen."+name, true) // remembered, so the review can say flowcli created it
	if c.State.Str("secrets.store") == "vault" {
		ref, err := c.Env.Keychain.Put(name, value)
		if err != nil {
			return err
		}
		return c.State.SetSecretRef(name, string(ref))
	}
	return StoreValue(c, name, value)
}

func generate() (string, error) {
	b := make([]byte, 32)
	if _, err := rand.Read(b); err != nil {
		return "", err
	}
	return hex.EncodeToString(b), nil
}

// ---- 5. database ---------------------------------------------------------------------------------------------------

type databaseStep struct{ cat *catalog.Catalog }

func (databaseStep) ID() string                { return "database" }
func (databaseStep) Title() string             { return "Which database?" }
func (databaseStep) Applies(*state.State) bool { return true }
func (d databaseStep) Run(c *steps.Context) error {
	if c.State.Str("target") == "docker" {
		c.Prompter.Say("Docker Compose runs its own PostgreSQL in a container, with a password flowcli generates. The data stays in a Docker volume.")
		c.State.Set("database.type", "compose-postgres")
		if _, done := c.State.Secrets["FLOWARK_PG_PASSWORD"]; !done {
			pw, err := generate()
			if err != nil {
				return err
			}
			return keepGenerated(c, "FLOWARK_PG_PASSWORD", pw)
		}
		return nil
	}

	if c.State.Str("target") == "minikube" {
		c.Prompter.Say("In minikube, Flowark keeps its data in a small SQLite database on a volume that stays when you stop Flowark. It is meant for trying Flowark; the Data export page moves it to a production database later.")
		c.State.Set("database.type", "sqlite (volume in minikube)")
		return nil
	}

	kinds := []prompt.Option{
		{Value: "h2", Label: "Use H2 (a file on this machine, good for a trial)"},
		{Value: "sqlite", Label: "Use SQLite (a file on this machine, good for a trial)"},
		{Value: "own", Label: "I have a database (PostgreSQL, MySQL, MariaDB or Oracle)"},
	}
	kind, err := c.Prompter.Select(prompt.Question{
		ID: "database.kind", Title: "Do you have a database for Flowark, or should I use a file?", Options: kinds,
		Default: remembered(kinds, c.State.Str("database.kind"), "h2"),
	})
	if err != nil {
		return err
	}
	c.State.Set("database.kind", kind)
	if kind != "own" {
		c.State.Set("database.type", kind)
		if c.Env.Local != nil {
			c.Prompter.Say("The data is kept in " + filepath.Join(c.Env.Local.Directory(), "data") + ", so it survives restarts.")
		}
		return nil
	}
	var opts []prompt.Option
	for _, db := range d.cat.Databases {
		if db.ID != "h2" && db.ID != "sqlite" {
			opts = append(opts, prompt.Option{Value: db.ID, Label: db.Name})
		}
	}
	typ, err := c.Prompter.Select(prompt.Question{ID: "database.type", Title: "Which database is it?", Options: opts})
	if err != nil {
		return err
	}
	db, _ := d.cat.Database(typ)
	c.State.Set("database.type", typ)
	for _, f := range db.Fields {
		qid := "database." + f.ID
		if f.Secret {
			if err := needSecret(c, f); err != nil {
				return err
			}
			continue
		}
		v, err := c.Prompter.Input(prompt.Question{ID: qid, Title: f.Prompt, Default: f.Default})
		if err != nil {
			return err
		}
		if v == "" {
			v = f.Default
		}
		c.State.Set(qid, v)
	}
	if c.Env.Dial != nil {
		addr := net.JoinHostPort(c.State.Str("database.host"), c.State.Str("database.port"))
		if err := c.Env.Dial(addr); err != nil {
			c.Prompter.Say(fmt.Sprintf("Could not reach %s: %v", addr, err))
			cont, err := c.Prompter.Confirm(prompt.Question{ID: "database.continue", Title: "Continue anyway?"})
			if err != nil {
				return err
			}
			if !cont {
				return prompt.ErrAborted
			}
		} else {
			c.Prompter.Say("The database at " + addr + " answers.")
		}
	}
	c.Prompter.Say("Flowark creates its tables on first start, so the database must be empty. It must also run in UTC.")
	return nil
}

// ---- 6. security, address, demo data ---------------------------------------------------------------------------------

type securityStep struct{ cat *catalog.Catalog }

func (securityStep) ID() string                { return "security" }
func (securityStep) Title() string             { return "Keys, address and demo data" }
func (securityStep) Applies(*state.State) bool { return true }
func (securityStep) Run(c *steps.Context) error {
	if _, done := c.State.Secrets["FLOWARK_SECURITY_SECRET"]; !done {
		key, err := generate()
		if err != nil {
			return err
		}
		if err := keepGenerated(c, "FLOWARK_SECURITY_SECRET", key); err != nil {
			return err
		}
		c.Prompter.Say("I generated the key that encrypts the secrets Flowark stores, and kept it where you chose.")
	}
	origin, err := c.Prompter.Input(prompt.Question{
		ID: "security.cors", Title: "At which address will people open Flowark?", Default: "http://localhost:5173",
		Help: "The browser address of the web app. Flowark only accepts calls from it.",
		Validate: func(s string) error {
			u, err := url.Parse(s)
			if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
				return fmt.Errorf("give a full address such as http://localhost:5173")
			}
			if c.State.Str("target") == "processes" && (u.Scheme != "http" || docker.LocalPort(s) == "") {
				return fmt.Errorf("run as programs, Flowark answers on this machine only: give an address like http://localhost:5173")
			}
			return nil
		},
	})
	if err != nil {
		return err
	}
	c.State.Set("security.cors", origin)
	seed, err := c.Prompter.Confirm(prompt.Question{ID: "security.seed", Title: "Load the demo data? (two example products to try Flowark with)"})
	if err != nil {
		return err
	}
	c.State.Set("security.seed", seed)
	c.Prompter.Say("Flowark has no sign-in yet. Put it behind your company's single sign-on, an authenticated ingress or a VPN before other people use it.")
	return nil
}

// ---- 8. AI Assist --------------------------------------------------------------------------------------------------

type aiStep struct{ cat *catalog.Catalog }

func (aiStep) ID() string                { return "ai" }
func (aiStep) Title() string             { return "AI Assist (optional)" }
func (aiStep) Applies(*state.State) bool { return true }
func (a aiStep) Run(c *steps.Context) error {
	on, err := c.Prompter.Confirm(prompt.Question{
		ID: "ai.enabled", Title: "Do you want to try Flowark with AI Assist?",
		Help: "You ask in natural language, like \"What happened to order ORD-1234?\" or \"Are my platforms OK?\". " +
			"Flowark's agent then reads your log and monitoring tools, read-only, and answers system by system.",
	})
	if err != nil {
		return err
	}
	c.State.Set("ai.enabled", on)
	if !on {
		return nil
	}

	var picked map[string][]string
	var used map[string]bool
	var chosen []string
	for {
		// One question for each kind of information: most teams use more than one tool, and not the same one for each.
		picked = map[string][]string{}
		used = map[string]bool{}
		for _, sig := range a.cat.Signals {
			var opts []prompt.Option
			for _, t := range a.cat.ToolsFor(sig.ID) {
				opts = append(opts, prompt.Option{Value: t.ID, Label: t.LabelFor(sig.ID)})
			}
			got, err := c.Prompter.MultiSelect(prompt.Question{ID: "ai.tools." + sig.ID, Title: sig.Title, Help: sig.Help, Options: opts})
			if err != nil {
				return err
			}
			picked[sig.ID] = got
			c.State.Set("ai.tools."+sig.ID, got)
			for _, id := range got {
				used[id] = true
			}
		}
		chosen = nil
		for _, t := range a.cat.Tools {
			if used[t.ID] {
				chosen = append(chosen, t.ID)
			}
		}
		if len(chosen) > 0 {
			break
		}
		none, err := c.Prompter.Confirm(prompt.Question{
			ID:    "ai.notools",
			Title: "You ticked no tool, so AI Assist has nothing to read. Continue without one?",
			Help:  "Choose No to pick again. In a list, move with the arrow keys, press Space to tick a tool, then Enter.",
		})
		if err != nil {
			return err
		}
		if none {
			break
		}
	}
	c.State.Set("ai.tools", chosen)
	if len(chosen) > 0 && c.State.Bool("security.seed") {
		keep, err := c.Prompter.Confirm(prompt.Question{
			ID:    "ai.seed.keep",
			Title: "The demo data lists example tools (Splunk, Kibana, Grafana...) that are not yours. Load it anyway?",
			Help:  "Without it Flowark starts empty: add your own tools in Organizations > Tools, or in the setup wizard.",
		})
		if err != nil {
			return err
		}
		c.State.Set("security.seed", keep)
	}

	for _, id := range chosen {
		tool, _ := a.cat.Tool(id)
		var kinds, read, linksOnly []string
		for _, sig := range a.cat.Signals {
			if inList(picked[sig.ID], id) {
				kinds = append(kinds, sig.Name)
				if tool.ReadsSignal(sig.ID) {
					read = append(read, sig.Name)
				} else {
					linksOnly = append(linksOnly, sig.Name)
				}
			}
		}
		c.Prompter.Say(fmt.Sprintf("%s, for %s:", tool.Name, strings.Join(kinds, ", ")))
		if tool.AI == "none" {
			c.Prompter.Say("  deep links only. AI Assist does not read " + tool.Name + " in this version.")
			continue
		}
		label := ""
		if tool.AI == "experimental" {
			label = " (experimental)"
		}
		c.Prompter.Say("  " + tool.Name + label + ": " + tool.Summary)
		if len(linksOnly) > 0 {
			c.Prompter.Say("  AI Assist reads it for " + strings.Join(read, " and ") + "; " + strings.Join(linksOnly, " and ") + " stay deep links only.")
		}
		c.Prompter.Say("Create a read-only credential for " + tool.Name + ":")
		for i, step := range tool.Guide.Steps {
			c.Prompter.Say(fmt.Sprintf("  %d. %s", i+1, step))
		}
		c.Prompter.Say("  Allowed reads (scopes or capabilities): " + strings.Join(tool.Guide.Scopes, ", "))
		for _, f := range tool.Settings {
			if err := askField(c, "ai.", f); err != nil {
				return err
			}
		}
	}

	var llmOpts []prompt.Option
	for _, l := range a.cat.LLM {
		llmOpts = append(llmOpts, prompt.Option{Value: l.ID, Label: l.Name, Disabled: !l.Available})
	}
	provider, err := c.Prompter.Select(prompt.Question{ID: "llm.provider", Title: "Which AI service should answer?", Options: llmOpts})
	if err != nil {
		return err
	}
	c.State.Set("ai.llm", provider)
	llm, _ := a.cat.LLMChoice(provider)
	kh := llm.KeyHelp
	if kh.Text != "" || kh.Page != "" {
		c.Prompter.Say("How to get access to " + llm.Name + ":")
		if kh.Text != "" {
			c.Prompter.Say("  " + kh.Text)
		}
		if kh.Page != "" {
			c.Prompter.Say("  Create the key here: " + kh.Page)
		}
		if kh.Docs != "" {
			c.Prompter.Say("  The provider's own guide: " + kh.Docs)
		}
	}
	for _, f := range llm.Fields {
		if err := askField(c, "llm.", f); err != nil {
			return err
		}
	}

	var lvl []prompt.Option
	for _, l := range a.cat.LogLevels {
		lvl = append(lvl, prompt.Option{Value: l.ID, Label: l.Name + ": " + l.Help})
	}
	level, err := c.Prompter.Select(prompt.Question{ID: "ai.loglevel", Title: "How much of each AI step should be logged?", Options: lvl})
	if err != nil {
		return err
	}
	c.State.Set("ai.loglevel", level)
	return nil
}

// askField asks for a setting that is not secret (an address, a site) and saves it; a secret is registered with
// instructions for adding it.
func askField(c *steps.Context, prefix string, f catalog.Field) error {
	if f.Secret {
		if err := needSecret(c, f); err != nil {
			return err
		}
		if prefix == "ai." {
			c.Prompter.Say("  Flowark's agent gets it as the environment variable " + f.Env + ". Later, in Flowark under Settings > Connectors,")
			c.Prompter.Say("  type  env:" + f.Env + "  as the Secret reference (never the token itself).")
		}
		return nil
	}
	qid := prefix + f.Env
	v, err := c.Prompter.Input(prompt.Question{ID: qid, Title: f.Prompt, Default: f.Default})
	if err != nil {
		return err
	}
	if v == "" {
		v = f.Default
	}
	c.State.Set(qid, v)
	return nil
}

// ---- 9. finish -----------------------------------------------------------------------------------------------------

type finishStep struct{ cat *catalog.Catalog }

func (finishStep) ID() string                { return "finish" }
func (finishStep) Title() string             { return "Review" }
func (finishStep) Applies(*state.State) bool { return true }

// SecretStatus is whether a secret the setup needs can be read yet.
type SecretStatus struct {
	Name      string
	Present   bool
	Generated bool // flowcli created it itself (the security key, the compose database password)
	Detail    string
}

// Label says in a few words where a secret stands: what the person sees in the review and in doctor.
func (s SecretStatus) Label() string {
	switch {
	case !s.Present:
		return "not added yet"
	case s.Generated:
		return "created by flowcli"
	}
	return "stored"
}

// Secrets lists every secret in the state and whether it can be read now.
func Secrets(c *steps.Context) []SecretStatus {
	names := make([]string, 0, len(c.State.Secrets))
	for n := range c.State.Secrets {
		names = append(names, n)
	}
	sort.Strings(names)
	out := make([]SecretStatus, 0, len(names))
	for _, n := range names {
		st := SecretStatus{Name: n, Generated: c.State.Bool("secretgen." + n)}
		if c.Env.Resolver != nil {
			if _, err := c.Env.Resolver.Resolve(secrets.Ref(c.State.Secrets[n])); err == nil {
				st.Present = true
			} else {
				st.Detail = err.Error()
			}
		}
		out = append(out, st)
	}
	return out
}

func (f finishStep) Run(c *steps.Context) error {
	s := c.State
	tg, _ := f.cat.Target(s.Str("target"))
	c.Prompter.Say("Here is what you chose:")
	c.Prompter.Say("  Where:     " + tg.Name)
	c.Prompter.Say("  Database:  " + s.Str("database.type"))
	c.Prompter.Say("  Address:   " + s.Str("security.cors"))
	if s.Bool("ai.enabled") {
		c.Prompter.Say("  AI Assist: on, answering with " + s.Str("ai.llm"))
		for _, sig := range f.cat.Signals {
			if got := s.List("ai.tools." + sig.ID); len(got) > 0 {
				c.Prompter.Say(fmt.Sprintf("    %-18s %s", sig.Name+":", strings.Join(got, ", ")))
			}
		}
	} else {
		c.Prompter.Say("  AI Assist: off")
	}
	var missing []string
	c.Prompter.Say("  Secrets (kept in " + storeName(c) + "; only labels are saved):")
	for _, st := range Secrets(c) {
		label := st.Label()
		if !st.Present {
			label = "add it at the end of the installation"
			missing = append(missing, st.Name)
		}
		c.Prompter.Say(fmt.Sprintf("    %-28s %s", st.Name, label))
	}
	if len(missing) > 0 {
		c.Prompter.Say("At the end of the installation, add what is still missing (flowcli doctor shows this list again):")
		for _, n := range missing {
			c.Prompter.Say("    flowcli secret set " + n)
		}
		if s.Str("secrets.store") == "envfile" {
			c.Prompter.Say("  (or add NAME=value lines to " + envPath(c) + " yourself)")
		}
	}
	c.Prompter.Say("Your answers are saved in " + s.Path() + ".")
	s.Set("setup.complete", true)
	if installable(s) {
		return nil // the install step follows, and ends with the closing note
	}
	c.Prompter.Say("Installing and starting Flowark for this target is added in a later version of flowcli.")
	closing(c)
	return nil
}

// closing is the last thing setup says: what the security key is for, because losing it cannot be undone.
func closing(c *steps.Context) {
	if _, ok := c.State.Secrets["FLOWARK_SECURITY_SECRET"]; ok {
		c.Prompter.Say("About FLOWARK_SECURITY_SECRET: it is the key that encrypts the secrets Flowark stores. flowcli created it and keeps it in " +
			storeName(c) + ". Back it up: if it is lost, the secrets Flowark has stored can no longer be read.")
	}
}

// storeName says where secrets are kept, in words for the person.
func storeName(c *steps.Context) string {
	switch c.State.Str("secrets.store") {
	case "envfile":
		return "the .env file " + envPath(c)
	case "vault":
		return "Vault (and the keychain for what flowcli created)"
	}
	return "the keychain"
}

// remembered gives the earlier answer as the preselected choice when it is one of the options (after going back), else the
// fallback.
func remembered(opts []prompt.Option, earlier, fallback string) string {
	for _, o := range opts {
		if o.Value == earlier && !o.Disabled {
			return earlier
		}
	}
	return fallback
}

func inList(list []string, s string) bool {
	for _, e := range list {
		if e == s {
			return true
		}
	}
	return false
}
