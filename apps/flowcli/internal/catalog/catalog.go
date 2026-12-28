// Package catalog is the list of everything flowcli asks and writes: targets, databases, tools, AI services and the
// environment variables each answer sets. It is one JSON file, embedded in the binary and read by the documentation
// build (`docs/site-src/build.py --check`), which checks every name in it against the code, so the CLI cannot drift away
// from what Flowark actually reads.
package catalog

import (
	_ "embed"
	"encoding/json"
	"fmt"
	"sort"
)

//go:embed catalog.json
var raw []byte

// Catalog is the whole file.
type Catalog struct {
	Version   int                `json:"version"`
	Home      string             `json:"home"` // where the project and its README live
	Places    []Place            `json:"places"`
	Mirrors   Mirrors            `json:"mirrors"`
	Signals   []Signal           `json:"signals"`
	Release   Release            `json:"release"`
	Targets   []Target           `json:"targets"`
	Databases []Database         `json:"databases"`
	Common    map[string]Setting `json:"common"`
	Tools     []Tool             `json:"tools"`
	LLM       []LLM              `json:"llm"`
	LogLevels []LogLevel         `json:"logLevels"`
	CLITools  []CLITool          `json:"cliTools"`
}

// CLITool is a vendor command line tool flowcli can install for the agent when it runs without its container image.
type CLITool struct {
	ID          string           `json:"id"`   // the program's name
	Tool        string           `json:"tool"` // the tool (Tools) it reads
	Version     string           `json:"version"`
	URL         string           `json:"url"`    // with {version} and {file}
	URLEnv      string           `json:"urlEnv"` // an environment variable that replaces the whole address (a company mirror)
	VersionArgs []string         `json:"versionArgs"`
	Assets      map[string]Asset `json:"assets"` // by "os/arch"
}

// Asset is one published archive of a CLITool.
type Asset struct {
	File   string `json:"file"`
	SHA256 string `json:"sha256"`
}

// MirrorField is one place a company may replace: an image, a registry or a download address. Empty always means the public one.
type MirrorField struct {
	ID        string   `json:"id"`
	Env       string   `json:"env"`
	Kind      string   `json:"kind"` // "image", "url" or "registry"
	Prompt    string   `json:"prompt"`
	Help      string   `json:"help"`
	AppliesTo []string `json:"appliesTo"` // "release" and/or "source"; empty means the group's
	Targets   []string `json:"targets"`   // the targets that use it ("docker", "minikube"); empty means all
}

// MirrorGroup is a set of replaceable sites asked about together.
type MirrorGroup struct {
	ID        string        `json:"id"`
	Name      string        `json:"name"`
	AppliesTo []string      `json:"appliesTo"`
	Fields    []MirrorField `json:"fields"`
}

// Mirrors are the sites a company with its own approved registries and repositories can replace.
type Mirrors struct {
	Groups []MirrorGroup `json:"groups"`
}

// For lists the groups, and in each the fields, that matter for a version ("release" or "source") on a target. A group with no field left
// is not listed.
func (m Mirrors) For(version, target string) []MirrorGroup {
	has := func(list []string, v string) bool {
		for _, e := range list {
			if e == v {
				return true
			}
		}
		return false
	}
	var out []MirrorGroup
	for _, g := range m.Groups {
		if !has(g.AppliesTo, version) {
			continue
		}
		var fields []MirrorField
		for _, f := range g.Fields {
			if (len(f.AppliesTo) == 0 || has(f.AppliesTo, version)) && (len(f.Targets) == 0 || has(f.Targets, target)) {
				fields = append(fields, f)
			}
		}
		if len(fields) == 0 {
			continue
		}
		g.Fields = fields
		out = append(out, g)
	}
	return out
}

// Place is the first choice: on this machine, or on a server or in the cloud.
type Place struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

// Release says where the ready-made files and images come from, so the person is told before anything is downloaded.
type Release struct {
	DocsURL        string   `json:"docsUrl"` // where the documentation site is published
	AssetsURL      string   `json:"assetsUrl"`
	AssetsWhat     string   `json:"assetsWhat"`
	ImagesRegistry string   `json:"imagesRegistry"`
	Images         []string `json:"images"`
}

// ImageNames lists the full image names, like ghcr.io/tatharoy/flowark-api.
func (r Release) ImageNames() []string {
	out := make([]string, len(r.Images))
	for i, im := range r.Images {
		out[i] = r.ImagesRegistry + "/" + im
	}
	return out
}

// Target is a way to run Flowark.
type Target struct {
	ID          string   `json:"id"`
	Group       string   `json:"group"` // the Place it belongs to
	Name        string   `json:"name"`
	Help        string   `json:"help"`
	Available   bool     `json:"available"`
	Needs       []string `json:"needs"`
	NeedsAI     []string `json:"needsAi"`
	NeedsSource []string `json:"needsSource"`
	// SourceOnly marks a target with no ready-made download yet: it is built from the source code.
	SourceOnly bool `json:"sourceOnly"`
}

// Field is one value asked for, set through an environment variable.
type Field struct {
	ID      string `json:"id"`
	Env     string `json:"env"`
	Prompt  string `json:"prompt"`
	Default string `json:"default"`
	Secret  bool   `json:"secret"`
	// Free marks a name flowcli chooses itself (it holds a secret and is referenced by key_ref): it is not checked
	// against the code.
	Free bool `json:"free"`
}

// Set is an environment variable flowcli sets to a fixed value.
type Set struct {
	Kind  string `json:"kind"`
	Key   string `json:"key"`
	Env   string `json:"env"`
	Value string `json:"value"`
}

// Setting is a single named variable (the "common" block).
type Setting struct {
	Env string `json:"env"`
}

// Database is a database Flowark can use.
type Database struct {
	ID          string   `json:"id"`
	Name        string   `json:"name"`
	Targets     []string `json:"targets"`
	Profile     string   `json:"profile"`
	DefaultPort string   `json:"defaultPort"`
	Fields      []Field  `json:"fields"`
	Sets        []Set    `json:"sets"`
}

// Guide is how to create a read-only credential for a tool.
type Guide struct {
	Scopes []string `json:"scopes"`
	Steps  []string `json:"steps"`
}

// Signal is a kind of information a team keeps in tools: logs, monitoring and APM, traces. Each is asked separately,
// because most teams use more than one tool and not the same one for each.
type Signal struct {
	ID    string `json:"id"`
	Name  string `json:"name"` // as used in a sentence: "monitoring and APM"
	Title string `json:"title"`
	Help  string `json:"help"`
}

// Tool is a log or monitoring tool and what AI Assist does with it ("full", "experimental" or "none" for links only).
type Tool struct {
	Offers    []string          `json:"offers"`    // the signals this tool can be picked for
	AISignals []string          `json:"aiSignals"` // the signals AI Assist reads in it (the rest stay deep links)
	Names     map[string]string `json:"names"`     // how it is called for a signal, when that differs ("Grafana Loki")
	ID        string            `json:"id"`
	Name      string            `json:"name"`
	AI        string            `json:"ai"`
	Summary   string            `json:"summary"`
	Guide     Guide             `json:"guide"`
	Settings  []Field           `json:"settings"`
}

// KeyHelp says how to get an access key for an AI service.
type KeyHelp struct {
	Page string `json:"page"` // where the key is created
	Docs string `json:"docs"` // the provider's own documentation
	Text string `json:"text"`
}

// LLM is an AI service the agent can use.
type LLM struct {
	KeyHelp   KeyHelp `json:"keyHelp"`
	ID        string  `json:"id"`
	Name      string  `json:"name"`
	Available bool    `json:"available"`
	Help      string  `json:"help"`
	Fields    []Field `json:"fields"`
	Sets      []Set   `json:"sets"`
}

// LogLevel is an AI logging level.
type LogLevel struct {
	ID   string `json:"id"`
	Name string `json:"name"`
	Help string `json:"help"`
}

// Load reads the embedded catalog.
func Load() (*Catalog, error) {
	var c Catalog
	if err := json.Unmarshal(raw, &c); err != nil {
		return nil, fmt.Errorf("the embedded catalog is invalid: %w", err)
	}
	return &c, nil
}

// Tool finds a tool by id.
func (c *Catalog) Tool(id string) (Tool, bool) {
	for _, t := range c.Tools {
		if t.ID == id {
			return t, true
		}
	}
	return Tool{}, false
}

// Signal finds a signal by id.
func (c *Catalog) Signal(id string) (Signal, bool) {
	for _, s := range c.Signals {
		if s.ID == id {
			return s, true
		}
	}
	return Signal{}, false
}

// ToolsFor lists the tools that can be picked for a signal, in catalog order.
func (c *Catalog) ToolsFor(signal string) []Tool {
	var out []Tool
	for _, t := range c.Tools {
		for _, o := range t.Offers {
			if o == signal {
				out = append(out, t)
				break
			}
		}
	}
	return out
}

// LabelFor is how a tool is shown when picked for a signal.
func (t Tool) LabelFor(signal string) string {
	if n, ok := t.Names[signal]; ok {
		return n
	}
	return t.Name
}

// ReadsSignal reports whether AI Assist reads this tool for the signal.
func (t Tool) ReadsSignal(signal string) bool {
	for _, s := range t.AISignals {
		if s == signal {
			return true
		}
	}
	return false
}

// TargetsIn lists the targets of one place.
func (c *Catalog) TargetsIn(place string) []Target {
	var out []Target
	for _, t := range c.Targets {
		if t.Group == place {
			out = append(out, t)
		}
	}
	return out
}

// Target finds a target by id.
func (c *Catalog) Target(id string) (Target, bool) {
	for _, t := range c.Targets {
		if t.ID == id {
			return t, true
		}
	}
	return Target{}, false
}

// Database finds a database by id.
func (c *Catalog) Database(id string) (Database, bool) {
	for _, d := range c.Databases {
		if d.ID == id {
			return d, true
		}
	}
	return Database{}, false
}

// LLMChoice finds an AI service by id.
func (c *Catalog) LLMChoice(id string) (LLM, bool) {
	for _, l := range c.LLM {
		if l.ID == id {
			return l, true
		}
	}
	return LLM{}, false
}

// Names is a set of names.
type Names map[string]bool

// Has reports whether a name is in the set.
func (n Names) Has(s string) bool { return n[s] }

// Sorted lists the names.
func (n Names) Sorted() []string {
	out := make([]string, 0, len(n))
	for k := range n {
		out = append(out, k)
	}
	sort.Strings(out)
	return out
}

func (c *Catalog) collect(free bool) Names {
	names := Names{}
	add := func(env string, isFree bool) {
		if env != "" && isFree == free {
			names[env] = true
		}
	}
	for _, d := range c.Databases {
		for _, f := range d.Fields {
			add(f.Env, f.Free)
		}
		for _, s := range d.Sets {
			add(s.Env+s.Key, false)
		}
	}
	for _, s := range c.Common {
		add(s.Env, false)
	}
	for _, g := range c.Mirrors.Groups {
		for _, f := range g.Fields {
			add(f.Env, false)
		}
	}
	for _, t := range c.Tools {
		for _, f := range t.Settings {
			add(f.Env, f.Free)
		}
	}
	for _, l := range c.LLM {
		for _, f := range l.Fields {
			add(f.Env, f.Free)
		}
		for _, s := range l.Sets {
			add(s.Env, false)
		}
	}
	return names
}

// EnvNames are the environment variable names that must exist in Flowark's code and configuration.
func (c *Catalog) EnvNames() Names { return c.collect(false) }

// FreeNames are names flowcli chooses itself, so they need not exist in the code.
func (c *Catalog) FreeNames() Names { return c.collect(true) }
