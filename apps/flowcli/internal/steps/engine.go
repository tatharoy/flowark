// Package steps is the step engine behind `flowcli setup`: each step asks what it needs, does its work, checks it
// worked, and is saved as done, so an interrupted setup continues where it stopped.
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
	// Run asks, does the work and verifies it. It returns an error when the step did not complete.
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

// Run executes every step that applies and is not done yet, saving after each one.
func (e *Engine) Run(c *Context) error {
	for i, st := range e.Steps {
		if !st.Applies(c.State) || c.State.IsDone(st.ID()) {
			continue
		}
		if e.Announce != nil {
			e.Announce(i+1, len(e.Steps), st.Title())
		}
		err := st.Run(c)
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
