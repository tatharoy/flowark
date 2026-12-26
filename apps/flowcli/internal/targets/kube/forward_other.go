//go:build !windows

package kube

import (
	"os/exec"
	"syscall"
)

// detach keeps the port-forward running after flowcli ends and apart from this terminal's Ctrl+C.
func detach(cmd *exec.Cmd) {
	cmd.SysProcAttr = &syscall.SysProcAttr{Setsid: true}
}
