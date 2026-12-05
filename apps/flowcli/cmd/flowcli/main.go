// flowcli guides a person through setting up Flowark.
package main

import (
	"fmt"
	"net"
	"os"
	"path/filepath"
	"runtime"
	"time"

	"github.com/tatharoy/flowark/apps/flowcli/internal/cli"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prereq"
	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
)

// version is set at build time: -ldflags "-X main.version=1.0.0".
var version = "dev"

func main() {
	envFile := filepath.Join(state.Home(), "flowark.env")
	deps := cli.Deps{
		StatePath: state.DefaultPath(),
		Version:   version,
		Env: func() steps.Env {
			return steps.Env{
				GOOS:     runtime.GOOS,
				Arch:     runtime.GOARCH,
				Tools:    prereq.New(prereq.OS{}),
				EnvFile:  secrets.EnvFileStore{Path: envFile},
				Resolver: &secrets.Resolver{EnvFile: envFile},
				Getenv:   os.Getenv,
				Dial: func(addr string) error {
					conn, err := net.DialTimeout("tcp", addr, 5*time.Second)
					if err != nil {
						return err
					}
					return conn.Close()
				},
			}
		},
	}
	if err := cli.NewRoot(deps).Execute(); err != nil {
		fmt.Fprintln(os.Stderr, "flowcli:", err)
		os.Exit(1)
	}
}
