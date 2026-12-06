// Package steps is the step engine behind `flowcli setup`: each step asks what it needs, does its work, checks it
// worked, and is saved as done, so an interrupted setup continues where it stopped, and the person can go back.
package steps

import (
	"errors"
	"fmt"

	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
)

// ErrPaused ends setup after the person stopped it. Progress is saved; running setup again continues.
var ErrPaused = errors.New("setup paused")

// Step is one stage of setup.
type Step interface {
	ID() string
	Title() string
	// Applies is asked just before the step would run, so it can depend on answers given by earlier steps.
	Applies(s *state.State) bool
	// Run asks, does the work and verifies it. It returns an error when the step did not complete. When the person
	// goes back it returns prompt.ErrBack (passed through from the prompter).
	Run(c *Context) error
}

// Context is what a step can use.
type Context struct {
	State    *state.State
	Prompter prompt.Prompter
	Env      Env
}

// Engine runs steps in order.
type Engine struct {
	Steps []Step
	// Announce, when set, is called before each step runs with its position among the steps that apply.
	Announce func(n, total int, title string)
}

// backPrompter counts the questions a step asks and lets the person go back from all but the very first one.
type backPrompter struct {
	prompt.Prompter
	asked   int
	noBack1 bool // the first question of the first step has nowhere to go back to
}

func (b *backPrompter) allow(q prompt.Question) prompt.Question {
	b.asked++
	q.AllowBack = !(b.noBack1 && b.asked == 1)
	return q
}

func (b *backPrompter) Select(q prompt.Question) (string, error) {
	return b.Prompter.Select(b.allow(q))
}
func (b *backPrompter) MultiSelect(q prompt.Question) ([]string, error) {
	return b.Prompter.MultiSelect(b.allow(q))
}
func (b *backPrompter) Input(q prompt.Question) (string, error) { return b.Prompter.Input(b.allow(q)) }
func (b *backPrompter) Password(q prompt.Question) (string, error) {
	return b.Prompter.Password(b.allow(q))
}
func (b *backPrompter) Confirm(q prompt.Question) (bool, error) {
	return b.Prompter.Confirm(b.allow(q))
}

// isFirst reports whether no step before i applies.
func (e *Engine) isFirst(s *state.State, i int) bool {
	for j := 0; j < i; j++ {
		if e.Steps[j].Applies(s) {
			return false
		}
	}
	return true
}

// previousInteractive is the nearest step before i that asked the person something (steps that only check things are
// skipped, or going back would land on one that moves straight on again). -1 when there is none.
func (e *Engine) previousInteractive(s *state.State, i int) int {
	for j := i - 1; j >= 0; j-- {
		if e.Steps[j].Applies(s) && s.IsInteractive(e.Steps[j].ID()) {
			return j
		}
	}
	return -1
}

// Run executes every step that applies and is not done yet, saving after each one.
func (e *Engine) Run(c *Context) error {
	for i := 0; i < len(e.Steps); i++ {
		st := e.Steps[i]
		if !st.Applies(c.State) || c.State.IsDone(st.ID()) {
			continue
		}
		if e.Announce != nil {
			e.Announce(i+1, len(e.Steps), st.Title())
		}
		bp := &backPrompter{Prompter: c.Prompter, noBack1: e.isFirst(c.State, i)}
		sub := *c
		sub.Prompter = bp
		err := st.Run(&sub)
		if bp.asked > 0 {
			c.State.MarkInteractive(st.ID())
		}

		if errors.Is(err, prompt.ErrBack) {
			if bp.asked > 1 {
				i-- // something was already answered in this step: ask it again from its first question
			} else if prev := e.previousInteractive(c.State, i); prev >= 0 {
				e.RestartFrom(c.State, e.Steps[prev].ID())
				i = prev - 1
			} else {
				i-- // nowhere to go back to
			}
			if saveErr := c.State.Save(); saveErr != nil {
				return saveErr
			}
			continue
		}
		if errors.Is(err, prompt.ErrAborted) {
			if saveErr := c.State.Save(); saveErr != nil {
				return saveErr
			}
			return ErrPaused
		}
		if err != nil {
			if saveErr := c.State.Save(); saveErr != nil {
				return fmt.Errorf("%w (and the progress could not be saved: %v)", err, saveErr)
			}
			return err
		}
		c.State.MarkDone(st.ID())
		if err := c.State.Save(); err != nil {
			return err
		}
	}
	return nil
}

// NextStep is the id of the first step that is not done yet and applies, and the number of steps; "" when all are done.
func (e *Engine) NextStep(s *state.State) (string, int) {
	for _, st := range e.Steps {
		if !s.IsDone(st.ID()) && st.Applies(s) {
			return st.ID(), len(e.Steps)
		}
	}
	return "", len(e.Steps)
}

// RestartFrom forgets the given step and every later one.
func (e *Engine) RestartFrom(s *state.State, id string) {
	order := make([]string, len(e.Steps))
	for i, st := range e.Steps {
		order[i] = st.ID()
	}
	s.ForgetFrom(order, id)
}

// Title returns the title of a step by id ("" when unknown).
func (e *Engine) Title(id string) string {
	for _, st := range e.Steps {
		if st.ID() == id {
			return st.Title()
		}
	}
	return ""
}
