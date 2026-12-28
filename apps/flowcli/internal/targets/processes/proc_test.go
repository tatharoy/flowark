package processes

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"
)

// TestMain also is the program the process tests run: this test binary, started again, which starts a child of its own and waits.
func TestMain(m *testing.M) {
	switch os.Getenv("FLOWCLI_TEST_PROGRAM") {
	case "parent":
		child := exec.Command(os.Args[0])
		child.Env = append(os.Environ(), "FLOWCLI_TEST_PROGRAM=child")
		if err := child.Start(); err != nil {
			os.Exit(1)
		}
		fmt.Println("child", child.Process.Pid)
		time.Sleep(time.Minute)
		os.Exit(0)
	case "child":
		time.Sleep(time.Minute)
		os.Exit(0)
	}
	os.Exit(m.Run())
}

func TestShouldTellAProcessFromAReusedPid(t *testing.T) {
	mark, ok := startMark(os.Getpid())
	if !ok || mark == "" {
		t.Fatalf("own start mark: %q %v", mark, ok)
	}
	procs := OSProcesses{}
	if !procs.Alive(Record{PID: os.Getpid(), Started: mark}) {
		t.Error("alive")
	}
	if procs.Alive(Record{PID: os.Getpid(), Started: "another time"}) {
		t.Error("a pid that another program has now is not ours")
	}
	if procs.Alive(Record{}) {
		t.Error("no pid")
	}
}

// Starts and ends only processes of this test.
func TestShouldStartInTheBackgroundAndEndTheWholeTree(t *testing.T) {
	log := filepath.Join(t.TempDir(), "p.log")
	procs := OSProcesses{}
	rec, err := procs.Start(Command{Name: "t", Argv: []string{os.Args[0]}, Env: append(os.Environ(), "FLOWCLI_TEST_PROGRAM=parent"), Log: log})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = procs.Kill(rec) })
	child := 0
	for i := 0; i < 100 && child == 0; i++ {
		data, _ := os.ReadFile(log)
		if f := strings.Fields(string(data)); len(f) == 2 {
			child, _ = strconv.Atoi(f[1])
		}
		time.Sleep(50 * time.Millisecond)
	}
	childMark, ok := startMark(child)
	if child == 0 || !ok || !procs.Alive(rec) {
		t.Fatalf("parent and child run: %d %v", child, ok)
	}
	// someone else's record with the same pid ends nothing
	if err := procs.Kill(Record{PID: rec.PID, Started: "another time"}); err != nil || !procs.Alive(rec) {
		t.Fatal("a reused pid must be left alone")
	}
	if err := procs.Kill(rec); err != nil {
		t.Fatal(err)
	}
	gone := func() bool { return !procs.Alive(rec) && !procs.Alive(Record{PID: child, Started: childMark}) }
	for i := 0; i < 100 && !gone(); i++ {
		time.Sleep(50 * time.Millisecond)
	}
	if !gone() {
		t.Error("the program and its child are both ended")
	}
}
