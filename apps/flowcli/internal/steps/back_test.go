package steps

import (
	"path/filepath"
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
)

// asker is a step that asks the given questions in order and records the answers it saw.
type asker struct {
	id        string
	questions []string
	ran       int
	saw       []string
}

func (a *asker) ID() string                { return a.id }
func (a *asker) Title() string             { return "Step " + a.id }
func (a *asker) Applies(*state.State) bool { return true }
func (a *asker) Run(c *Context) error {
	a.ran++
	for _, q := range a.questions {
		v, err := c.Prompter.Select(prompt.Question{ID: q, Title: q, Options: []prompt.Option{
			{Value: "x", Label: "x"}, {Value: "y", Label: "y"}, {Value: "ok", Label: "ok"},
		}})
		if err != nil {
			return err
		}
		a.saw = append(a.saw, q+"="+v)
	}
	return nil
}

func backCtx(t *testing.T, answers map[string]any) (*Context, *prompt.Scripted) {
	t.Helper()
	s, err := state.Load(filepath.Join(t.TempDir(), "state.yaml"))
	if err != nil {
		t.Fatal(err)
	}
	script := &prompt.Scripted{Answers: answers}
	return &Context{State: s, Prompter: script}, script
}

func TestShouldGoBackToThePreviousQuestionAndAnswerItAgain(t *testing.T) {
	c, script := backCtx(t, map[string]any{
		"a1": prompt.Seq{"x", "y"},
		"b1": prompt.Seq{"<back>", "ok"},
	})
	a, b := &asker{id: "a", questions: []string{"a1"}}, &asker{id: "b", questions: []string{"b1"}}
	if err := (&Engine{Steps: []Step{a, b}}).Run(c); err != nil {
		t.Fatal(err)
	}
	if strings.Join(a.saw, ",") != "a1=x,a1=y" || strings.Join(b.saw, ",") != "b1=ok" {
		t.Fatalf("a saw %v, b saw %v", a.saw, b.saw)
	}
	if strings.Join(script.Asked, ",") != "a1,b1,a1,b1" {
		t.Fatalf("asked %v", script.Asked)
	}
	if !c.State.IsDone("a") || !c.State.IsDone("b") {
		t.Fatalf("done = %v", c.State.Done)
	}
}

func TestShouldSkipStepsThatOnlyCheckThingsWhenGoingBack(t *testing.T) {
	c, script := backCtx(t, map[string]any{
		"a1": prompt.Seq{"x", "y"},
		"b1": prompt.Seq{"<back>", "ok"},
	})
	a, check, b := &asker{id: "a", questions: []string{"a1"}}, &fakeStep{id: "check"}, &asker{id: "b", questions: []string{"b1"}}
	if err := (&Engine{Steps: []Step{a, check, b}}).Run(c); err != nil {
		t.Fatal(err)
	}
	if strings.Join(script.Asked, ",") != "a1,b1,a1,b1" {
		t.Fatalf("going back from b must land on the step that asked, not the check: %v", script.Asked)
	}
}

func TestShouldRestartTheSameStepWhenGoingBackAfterAnAnswerInIt(t *testing.T) {
	c, script := backCtx(t, map[string]any{
		"a1": "x",
		"s1": prompt.Seq{"x", "y"},
		"s2": prompt.Seq{"<back>", "ok"},
	})
	a, s := &asker{id: "a", questions: []string{"a1"}}, &asker{id: "s", questions: []string{"s1", "s2"}}
	if err := (&Engine{Steps: []Step{a, s}}).Run(c); err != nil {
		t.Fatal(err)
	}
	if a.ran != 1 {
		t.Errorf("the earlier step must not run again, it ran %d times", a.ran)
	}
	if strings.Join(script.Asked, ",") != "a1,s1,s2,s1,s2" {
		t.Fatalf("asked %v", script.Asked)
	}
	if strings.Join(s.saw, ",") != "s1=x,s1=y,s2=ok" {
		t.Fatalf("saw %v", s.saw)
	}
}

func TestShouldNotOfferBackOnTheVeryFirstQuestion(t *testing.T) {
	c, script := backCtx(t, map[string]any{"a1": "x", "a2": "x", "b1": "x"})
	a, b := &asker{id: "a", questions: []string{"a1", "a2"}}, &asker{id: "b", questions: []string{"b1"}}
	if err := (&Engine{Steps: []Step{a, b}}).Run(c); err != nil {
		t.Fatal(err)
	}
	if script.Questions["a1"].AllowBack {
		t.Error("the first question has nowhere to go back to")
	}
	if !script.Questions["a2"].AllowBack || !script.Questions["b1"].AllowBack {
		t.Error("every later question offers a way back")
	}
}

func TestShouldAskAgainWhenThereIsNothingToGoBackTo(t *testing.T) {
	c, script := backCtx(t, map[string]any{"b1": prompt.Seq{"<back>", "ok"}})
	check, b := &fakeStep{id: "check"}, &asker{id: "b", questions: []string{"b1"}}
	if err := (&Engine{Steps: []Step{check, b}}).Run(c); err != nil {
		t.Fatal(err)
	}
	if strings.Join(script.Asked, ",") != "b1,b1" {
		t.Fatalf("asked %v", script.Asked)
	}
}

func TestShouldRememberWhichStepsAskedSoBackWorksAfterAResume(t *testing.T) {
	c, _ := backCtx(t, map[string]any{"a1": "x", "b1": "x"})
	a, check := &asker{id: "a", questions: []string{"a1"}}, &fakeStep{id: "check"}
	if err := (&Engine{Steps: []Step{a, check}}).Run(c); err != nil {
		t.Fatal(err)
	}
	reloaded, err := state.Load(c.State.Path())
	if err != nil {
		t.Fatal(err)
	}
	if !reloaded.IsInteractive("a") || reloaded.IsInteractive("check") {
		t.Fatalf("interactive = %v", reloaded.Interactive)
	}
}
