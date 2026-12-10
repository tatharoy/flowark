// Package state is flowcli's memory between runs: the answers given, the steps finished and the references to secrets.
// It never holds a secret value, so the file is safe to show in a support request (and is written privately anyway).
package state

import (
	"fmt"
	"os"
	"path/filepath"

	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
	"gopkg.in/yaml.v3"
)

// State is what is saved in ~/.flowark/state.yaml.
type State struct {
	Version int            `yaml:"version"`
	Answers map[string]any `yaml:"answers,omitempty"`
	Done    []string       `yaml:"done,omitempty"`
	// Interactive lists the steps that asked the person something, so "back" skips steps that only check things.
	Interactive []string          `yaml:"interactive,omitempty"`
	Secrets     map[string]string `yaml:"secrets,omitempty"`

	path string
}

// Home is the folder flowcli keeps its files in: $FLOWARK_HOME, else ~/.flowark.
func Home() string {
	if h := os.Getenv("FLOWARK_HOME"); h != "" {
		return h
	}
	dir, err := os.UserHomeDir()
	if err != nil {
		dir = "."
	}
	return filepath.Join(dir, ".flowark")
}

// DefaultPath is the state file in Home.
func DefaultPath() string { return filepath.Join(Home(), "state.yaml") }

// Load reads the state file; a missing file is an empty state that Save will create.
func Load(path string) (*State, error) {
	s := &State{Version: 1, Answers: map[string]any{}, Secrets: map[string]string{}, path: path}
	data, err := os.ReadFile(path)
	if os.IsNotExist(err) {
		return s, nil
	}
	if err != nil {
		return nil, fmt.Errorf("cannot read %s: %w", path, err)
	}
	if err := yaml.Unmarshal(data, s); err != nil {
		return nil, fmt.Errorf("%s is not valid (delete it to start over): %w", path, err)
	}
	if s.Answers == nil {
		s.Answers = map[string]any{}
	}
	if s.Secrets == nil {
		s.Secrets = map[string]string{}
	}
	s.path = path
	return s, nil
}

// Save writes the file privately and atomically.
func (s *State) Save() error {
	if s.path == "" {
		return fmt.Errorf("state has no file")
	}
	if err := os.MkdirAll(filepath.Dir(s.path), 0o700); err != nil {
		return err
	}
	data, err := yaml.Marshal(s)
	if err != nil {
		return err
	}
	tmp := s.path + ".tmp"
	if err := os.WriteFile(tmp, data, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, s.path)
}

// Reset forgets every answer, finished step and secret reference. The secrets themselves stay where they are stored.
func (s *State) Reset() {
	s.Answers = map[string]any{}
	s.Done = nil
	s.Interactive = nil
	s.Secrets = map[string]string{}
}

// ResetKeeping forgets everything except the named secrets (their references and the note that flowcli created them).
func (s *State) ResetKeeping(secretNames ...string) {
	keep := map[string]string{}
	gen := map[string]bool{}
	for _, n := range secretNames {
		if ref, ok := s.Secrets[n]; ok {
			keep[n] = ref
			gen[n] = s.Bool("secretgen." + n)
		}
	}
	s.Reset()
	for n, ref := range keep {
		s.Secrets[n] = ref
		if gen[n] {
			s.Set("secretgen."+n, true)
		}
	}
}

// Path is the file this state is saved to.
func (s *State) Path() string { return s.path }

// Set saves an answer.
func (s *State) Set(key string, value any) {
	if s.Answers == nil {
		s.Answers = map[string]any{}
	}
	s.Answers[key] = value
}

// Str reads an answer as text ("" when missing).
func (s *State) Str(key string) string {
	if v, ok := s.Answers[key].(string); ok {
		return v
	}
	return ""
}

// Bool reads an answer as a yes or no.
func (s *State) Bool(key string) bool {
	v, _ := s.Answers[key].(bool)
	return v
}

// List reads an answer as a list of texts.
func (s *State) List(key string) []string {
	switch v := s.Answers[key].(type) {
	case []string:
		return v
	case []any:
		out := make([]string, 0, len(v))
		for _, e := range v {
			if str, ok := e.(string); ok {
				out = append(out, str)
			}
		}
		return out
	}
	return nil
}

// SetSecretRef remembers where a secret lives. A value that looks like a token is refused, so a pasted secret can
// never end up in the file by mistake.
func (s *State) SetSecretRef(name, ref string) error {
	if secrets.LooksLikeSecret(ref) {
		return fmt.Errorf("%s looks like a secret value, not a reference: store it in the keychain, a .env file or Vault and save the reference", name)
	}
	if _, _, err := secrets.Parse(ref); err != nil {
		return err
	}
	if s.Secrets == nil {
		s.Secrets = map[string]string{}
	}
	s.Secrets[name] = ref
	return nil
}

// MarkDone records a finished step once.
func (s *State) MarkDone(id string) {
	if !s.IsDone(id) {
		s.Done = append(s.Done, id)
	}
}

// MarkInteractive records that a step asked the person something.
func (s *State) MarkInteractive(id string) {
	for _, d := range s.Interactive {
		if d == id {
			return
		}
	}
	s.Interactive = append(s.Interactive, id)
}

// IsInteractive reports whether a step asked the person something.
func (s *State) IsInteractive(id string) bool {
	for _, d := range s.Interactive {
		if d == id {
			return true
		}
	}
	return false
}

// IsDone reports whether a step finished.
func (s *State) IsDone(id string) bool {
	for _, d := range s.Done {
		if d == id {
			return true
		}
	}
	return false
}

// ForgetFrom un-does the given step and every later one in order, so setup runs them again.
func (s *State) ForgetFrom(order []string, id string) {
	drop := map[string]bool{}
	seen := false
	for _, o := range order {
		if o == id {
			seen = true
		}
		if seen {
			drop[o] = true
		}
	}
	kept := s.Done[:0]
	for _, d := range s.Done {
		if !drop[d] {
			kept = append(kept, d)
		}
	}
	s.Done = kept
}
