//go:build windows

package kube

import (
	"os/exec"
	"syscall"
)

// detach keeps the port-forward running after flowcli ends and apart from this terminal's Ctrl+C.
func detach(cmd *exec.Cmd) {
	const detachedProcess, newProcessGroup = 0x00000008, 0x00000200
	cmd.SysProcAttr = &syscall.SysProcAttr{CreationFlags: detachedProcess | newProcessGroup, HideWindow: true}
}
