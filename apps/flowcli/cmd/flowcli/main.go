// flowcli guides a person through setting up Flowark.
package main

import (
	"fmt"
	"net"
	"os"
	"path/filepath"
	"runtime"
	"time"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/cli"
	"github.com/tatharoy/flowark/apps/flowcli/internal/prereq"
	"github.com/tatharoy/flowark/apps/flowcli/internal/secrets"
	"github.com/tatharoy/flowark/apps/flowcli/internal/setup"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
	"github.com/tatharoy/flowark/apps/flowcli/internal/steps"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/kube"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/processes"
	"github.com/tatharoy/flowark/apps/flowcli/internal/vendorcli"
)

// version is set at build time: -ldflags "-X main.version=1.0.0".
var version = "dev"

func main() {
	envFile := filepath.Join(state.Home(), "flowark.env")
	compose := docker.NewProject(filepath.Join(state.Home(), "docker"))
	minikube := kube.NewProject(filepath.Join(state.Home(), "minikube"))
	// absolute: the programs run in their own folder, so a relative FLOWARK_HOME would point elsewhere for them
	home, err := filepath.Abs(state.Home())
	if err != nil {
		home = state.Home()
	}
	local := processes.NewProject(filepath.Join(home, "processes"))
	var clis steps.VendorCLIs
	if cat, err := catalog.Load(); err == nil {
		clis = vendorcli.New(filepath.Join(home, "tools"), runtime.GOOS, runtime.GOARCH, cat.CLITools)
	}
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
				HasFile: func(path string) bool {
					_, err := os.Stat(path)
					return err == nil
				},
				SourceGuess: func() string {
					wd, err := os.Getwd()
					if err != nil {
						return ""
					}
					return setup.FindSource(wd, func(p string) bool { _, err := os.Stat(p); return err == nil })
				},
				Compose:  compose,
				Kube:     minikube,
				Local:    local,
				CLIs:     clis,
				PortFree: docker.PortFree,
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
