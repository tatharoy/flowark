package processes

import (
	"os"
	"os/exec"
)

// Command is a program to run in the background, with its output going to Log.
type Command struct {
	Name string
	Argv []string
	Dir  string
	Env  []string
	Log  string
}

// Record names one process: the pid and when it started, so a pid given to another program later is not mistaken for ours.
type Record struct {
	PID     int    `json:"pid"`
	Started string `json:"started"`
}

// Processes starts, finds and ends background programs.
type Processes interface {
	Start(c Command) (Record, error)
	Alive(r Record) bool
	Kill(r Record) error
}

// OSProcesses is the real operating system.
type OSProcesses struct{}

// Start runs the program apart from this terminal, so it stays after flowcli ends.
func (o OSProcesses) Start(c Command) (Record, error) {
	log, err := os.OpenFile(c.Log, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o600)
	if err != nil {
		return Record{}, err
	}
	defer log.Close()
	cmd := exec.Command(c.Argv[0], c.Argv[1:]...)
	cmd.Dir, cmd.Env = c.Dir, c.Env
	cmd.Stdout, cmd.Stderr = log, log
	detach(cmd)
	if err := cmd.Start(); err != nil {
		return Record{}, err
	}
	mark, _ := startMark(cmd.Process.Pid)
	rec := Record{PID: cmd.Process.Pid, Started: mark}
	go func() { _ = cmd.Wait() }() // reaps a program that ends while flowcli is still waiting for it
	return rec, nil
}

// Alive reports whether the process of the record still runs.
func (OSProcesses) Alive(r Record) bool {
	if r.PID <= 0 || r.Started == "" {
		return false
	}
	mark, ok := startMark(r.PID)
	return ok && mark == r.Started
}

// Kill ends the process and everything it started. It does nothing when the pid is no longer that process.
func (o OSProcesses) Kill(r Record) error {
	if !o.Alive(r) {
		return nil
	}
	return killTree(r.PID)
}
