package steps

import (
	"github.com/tatharoy/flowark/apps/flowcli/internal/prereq"
	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
)

// Env is the machine setup runs on. Steps use it instead of the real operating system, so tests can fake every part.
type Env struct {
	GOOS string
	Arch string
	// Tools detects and installs prerequisites.
	Tools Tools
	// Secret stores for each place a secret can live, and the resolver to read them back.
	Keychain secrets.KeychainStore
	EnvFile  secrets.EnvFileStore
	Resolver *secrets.Resolver
	// Dial checks that host:port accepts connections (a database, a tool). Replaceable in tests.
	Dial func(addr string) error
	// Getenv reads an environment variable (os.Getenv in the real tool; nil means none are set).
	Getenv func(key string) string
}

// Get reads an environment variable, or "" when none can be read.
func (e Env) Get(key string) string {
	if e.Getenv == nil {
		return ""
	}
	return e.Getenv(key)
}

// Tools is what steps need from the prerequisite checks (implemented by prereq.Tools).
type Tools interface {
	Check(id string) prereq.Status
	// InstallCommand describes how a missing tool is installed on this machine; ok is false when flowcli will not or
	// cannot, and the note then says what the person should do.
	InstallCommand(id string) (cmd []string, note string, ok bool)
	// Install runs the command and returns once it finished.
	Install(cmd []string) error
	Name(id string) string
}
