//go:build windows

package processes

import (
	"fmt"
	"os/exec"
	"strconv"
	"syscall"
)

// detach: a hidden console of its own, so closing the terminal or Ctrl+C does not end it, and the programs it starts open no window.
func detach(cmd *exec.Cmd) {
	const newProcessGroup, noWindow = 0x00000200, 0x08000000
	cmd.SysProcAttr = &syscall.SysProcAttr{CreationFlags: newProcessGroup | noWindow}
}

// startMark is the creation time of a running process.
func startMark(pid int) (string, bool) {
	const queryLimited, stillActive = 0x1000, 259
	h, err := syscall.OpenProcess(queryLimited, false, uint32(pid))
	if err != nil {
		return "", false
	}
	defer func() { _ = syscall.CloseHandle(h) }()
	var code uint32
	if err := syscall.GetExitCodeProcess(h, &code); err != nil || code != stillActive {
		return "", false
	}
	var created, exited, kernel, user syscall.Filetime
	if err := syscall.GetProcessTimes(h, &created, &exited, &kernel, &user); err != nil {
		return "", false
	}
	return strconv.FormatInt(created.Nanoseconds(), 10), true
}

func killTree(pid int) error {
	out, err := exec.Command("taskkill", "/T", "/F", "/PID", strconv.Itoa(pid)).CombinedOutput()
	if err != nil {
		if _, running := startMark(pid); running {
			return fmt.Errorf("%w: %s", err, out)
		}
	}
	return nil
}
