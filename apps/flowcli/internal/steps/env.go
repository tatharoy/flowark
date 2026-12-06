package steps

import (
	"github.com/tatharoy/flowark/apps/flowcli/internal/prereq"
	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/kube"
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
	// Compose installs and runs Flowark with Docker Compose (nil where it is not used).
	Compose Compose
	// Kube installs and runs Flowark in minikube with Helm (nil where it is not used).
	Kube Kube
	// PortFree reports whether a TCP port on this machine can be used (nil: not checked).
	PortFree func(port int) bool
	// SourceGuess is the Flowark source folder found from where flowcli was started ("" when there is none).
	SourceGuess func() string
	// HasFile reports whether a file exists (os.Stat in the real tool).
	HasFile func(path string) bool
	// Getenv reads an environment variable (os.Getenv in the real tool; nil means none are set).
	Getenv func(key string) string
}

// Compose is the Docker Compose installation (implemented by docker.Project).
type Compose interface {
	Prepare(env docker.Env, fromSource bool) error
	// SetSource says where the Flowark source code is, for a build from source.
	SetSource(dir string)
	// Use points the commands at the files of an installation that is already written.
	Use(fromSource bool)
	Up() error
	WaitHealthy() error
	Stop() error
	Status() (string, error)
	Logs(service string) error
	WebURL() string
	APIURL() string
	Directory() string
	// Existing lists what an earlier installation left in Docker.
	Existing() (docker.Existing, error)
	// Remove deletes the containers; the database volume only when keepData is false.
	Remove(keepData bool) error
}

// Kube is the minikube installation (implemented by kube.Project).
type Kube interface {
	Prepare(spec kube.Spec, fromSource bool) error
	// SetSource says where the Flowark source code is, for a build from source.
	SetSource(dir string)
	// Use points the commands at an installation that is already written.
	Use(fromSource bool)
	ClusterRunning() bool
	StartCluster() error
	Up() error
	WaitHealthy() error
	Stop() error
	Status() (string, error)
	Logs(service string) error
	WebURL() string
	Directory() string
	// Existing lists what an earlier installation left in the cluster.
	Existing() (docker.Existing, error)
	// Remove deletes the release; the data (volume claim and security key) only when keepData is false.
	Remove(keepData bool) error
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
