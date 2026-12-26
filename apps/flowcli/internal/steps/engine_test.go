package steps

import (
	"errors"
	"path/filepath"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
)

type fakeStep struct {
	id      string
	applies func(*state.State) bool
	run     func(*Context) error
	ran     int
}

func (f *fakeStep) ID() string    { return f.id }
func (f *fakeStep) Title() string { return "Step " + f.id }
func (f *fakeStep) Applies(s *state.State) bool {
	return f.applies == nil || f.applies(s)
}
func (f *fakeStep) Run(c *Context) error {
	f.ran++
	if f.run != nil {
		return f.run(c)
	}
	return nil
}

func newCtx(t *testing.T) *Context {
	s, err := state.Load(filepath.Join(t.TempDir(), "state.yaml"))
	if err != nil {
		t.Fatal(err)
	}
	return &Context{State: s, Prompter: &prompt.Scripted{}}
}

func TestShouldRunStepsInOrderAndSaveEachOne(t *testing.T) {
	c := newCtx(t)
	a, b := &fakeStep{id: "a"}, &fakeStep{id: "b"}
	if err := (&Engine{Steps: []Step{a, b}}).Run(c); err != nil {
		t.Fatal(err)
	}
	if a.ran != 1 || b.ran != 1 {
		t.Fatalf("ran a=%d b=%d", a.ran, b.ran)
	}
	reloaded, _ := state.Load(c.State.Path())
	if !reloaded.IsDone("a") || !reloaded.IsDone("b") {
		t.Fatalf("done = %v", reloaded.Done)
	}
}

func TestShouldSkipStepsThatDoNotApply(t *testing.T) {
	c := newCtx(t)
	skipped := &fakeStep{id: "x", applies: func(*state.State) bool { return false }}
	if err := (&Engine{Steps: []Step{skipped}}).Run(c); err != nil {
		t.Fatal(err)
	}
	if skipped.ran != 0 || c.State.IsDone("x") {
		t.Fatal("a step that does not apply must not run or be marked done")
	}
}

func TestShouldEvaluateAppliesAfterEarlierStepsHaveSetAnswers(t *testing.T) {
	c := newCtx(t)
	first := &fakeStep{id: "first", run: func(c *Context) error { c.State.Set("ai", true); return nil }}
	second := &fakeStep{id: "second", applies: func(s *state.State) bool { return s.Bool("ai") }}
	if err := (&Engine{Steps: []Step{first, second}}).Run(c); err != nil {
		t.Fatal(err)
	}
	if second.ran != 1 {
		t.Fatal("second step depends on an answer of the first")
	}
}

func TestShouldResumeAfterTheLastFinishedStep(t *testing.T) {
	c := newCtx(t)
	a := &fakeStep{id: "a"}
	boom := errors.New("boom")
	failing := &fakeStep{id: "b", run: func(*Context) error { return boom }}
	if err := (&Engine{Steps: []Step{a, failing}}).Run(c); !errors.Is(err, boom) {
		t.Fatalf("err = %v", err)
	}
	if !c.State.IsDone("a") || c.State.IsDone("b") {
		t.Fatalf("done = %v", c.State.Done)
	}

	// second run: a is not repeated, b runs again and now succeeds
	failing.run = nil
	if err := (&Engine{Steps: []Step{a, failing}}).Run(c); err != nil {
		t.Fatal(err)
	}
	if a.ran != 1 || failing.ran != 2 {
		t.Fatalf("a ran %d times, b ran %d times", a.ran, failing.ran)
	}
}

func TestShouldSaveProgressAndStopQuietlyWhenTheUserAborts(t *testing.T) {
	c := newCtx(t)
	a := &fakeStep{id: "a"}
	quit := &fakeStep{id: "b", run: func(*Context) error { return prompt.ErrAborted }}
	err := (&Engine{Steps: []Step{a, quit}}).Run(c)
	if !errors.Is(err, ErrPaused) {
		t.Fatalf("err = %v, want ErrPaused", err)
	}
	reloaded, _ := state.Load(c.State.Path())
	if !reloaded.IsDone("a") {
		t.Fatal("finished steps must be saved before stopping")
	}
}

func TestShouldReportWhereItWouldResume(t *testing.T) {
	c := newCtx(t)
	c.State.MarkDone("a")
	e := &Engine{Steps: []Step{&fakeStep{id: "a"}, &fakeStep{id: "b"}, &fakeStep{id: "c"}}}
	next, total := e.NextStep(c.State)
	if next != "b" || total != 3 {
		t.Fatalf("next = %q of %d", next, total)
	}
	c.State.MarkDone("b")
	c.State.MarkDone("c")
	if next, _ := e.NextStep(c.State); next != "" {
		t.Fatalf("everything is done, next = %q", next)
	}
}

func TestShouldRunAgainFromAStepWhenRestarted(t *testing.T) {
	c := newCtx(t)
	a, b := &fakeStep{id: "a"}, &fakeStep{id: "b"}
	e := &Engine{Steps: []Step{a, b}}
	_ = e.Run(c)
	e.RestartFrom(c.State, "b")
	_ = e.Run(c)
	if a.ran != 1 || b.ran != 2 {
		t.Fatalf("a ran %d, b ran %d", a.ran, b.ran)
	}
}
