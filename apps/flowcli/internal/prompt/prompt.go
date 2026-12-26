// Package prompt is how flowcli talks to the person: a small interface with a real terminal form (huh) and a scripted
// one for tests and for replaying saved answers.
package prompt

import (
	"errors"
	"fmt"
	"io"
	"strings"
)

// ErrAborted is returned when the person stops (Ctrl+C). Setup saves its progress and ends without an error message.
var ErrAborted = errors.New("stopped by the user")

// ErrBack is returned when the person chose to go back to the previous question.
var ErrBack = errors.New("go back")

// BackValue is the value of the "Back" choice a terminal adds to a menu or a list.
const BackValue = "\x00back"

// BackText is what a person types in a text question to go back.
const BackText = "<"

// Option is one choice in a select.
type Option struct {
	Value    string
	Label    string
	Help     string // one line shown next to the label
	Disabled bool   // shown but not selectable, for choices that are not available yet
}

// Question is what to ask.
type Question struct {
	ID       string // stable key, used by the scripted prompter and in state
	Title    string
	Help     string
	Options  []Option
	Default  string
	Validate func(string) error
	// AllowBack adds a way back to the previous question. The step engine sets it; steps never do.
	AllowBack bool
}

// Seq is a scripted answer that changes each time the question is asked: the first value now, the next one after a
// "back". The last value repeats. It lets tests walk back and forward.
type Seq []any

// Prompter asks the person. Implementations must never echo a Password answer.
type Prompter interface {
	Select(q Question) (string, error)
	MultiSelect(q Question) ([]string, error)
	Input(q Question) (string, error)
	Password(q Question) (string, error)
	Confirm(q Question) (bool, error)
	// Say prints a line of information (a note, a command that is about to run, a warning).
	Say(text string)
}

// Scripted answers from a map keyed by Question.ID. A missing answer is an error, so a replay that does not cover every
// question fails loudly instead of waiting for a keyboard.
type Scripted struct {
	Answers map[string]any
	Said    []string
	Asked   []string
	// Questions keeps every question asked, by id, so tests can check titles and help texts.
	Questions map[string]Question
	Out       io.Writer // when set, what is said is also printed (a replay from a file shows its progress)
}

func (s *Scripted) take(q Question) (any, error) {
	s.Asked = append(s.Asked, q.ID)
	if s.Questions == nil {
		s.Questions = map[string]Question{}
	}
	s.Questions[q.ID] = q
	v, ok := s.Answers[q.ID]
	if !ok {
		return nil, fmt.Errorf("no scripted answer for %q", q.ID)
	}
	if seq, isSeq := v.(Seq); isSeq && len(seq) > 0 {
		v = seq[0]
		if len(seq) > 1 {
			s.Answers[q.ID] = seq[1:]
		}
	}
	if str, isStr := v.(string); isStr && str == "<back>" {
		if !q.AllowBack {
			return nil, fmt.Errorf("%q cannot go back: it is the first question", q.ID)
		}
		return nil, ErrBack
	}
	return v, nil
}

func (s *Scripted) Select(q Question) (string, error) {
	v, err := s.take(q)
	if err != nil {
		return "", err
	}
	str := fmt.Sprint(v)
	for _, o := range q.Options {
		if o.Value == str {
			if o.Disabled {
				return "", fmt.Errorf("option %q of %q is not available", str, q.ID)
			}
			return str, nil
		}
	}
	return "", fmt.Errorf("%q is not an option of %q", str, q.ID)
}

func (s *Scripted) MultiSelect(q Question) ([]string, error) {
	v, err := s.take(q)
	if err != nil {
		return nil, err
	}
	switch list := v.(type) {
	case []string:
		return list, nil
	case []any:
		out := make([]string, len(list))
		for i, e := range list {
			out[i] = fmt.Sprint(e)
		}
		return out, nil
	case string:
		if list == "" {
			return nil, nil
		}
		return strings.Split(list, ","), nil
	}
	return nil, fmt.Errorf("answer to %q is not a list", q.ID)
}

func (s *Scripted) Input(q Question) (string, error) {
	v, err := s.take(q)
	if err != nil {
		return "", err
	}
	str := fmt.Sprint(v)
	if q.Validate != nil {
		if err := q.Validate(str); err != nil {
			return "", fmt.Errorf("%q: %w", q.ID, err)
		}
	}
	return str, nil
}

func (s *Scripted) Password(q Question) (string, error) { return s.Input(q) }

func (s *Scripted) Confirm(q Question) (bool, error) {
	v, err := s.take(q)
	if err != nil {
		return false, err
	}
	b, ok := v.(bool)
	if !ok {
		return false, fmt.Errorf("answer to %q is not yes or no", q.ID)
	}
	return b, nil
}

func (s *Scripted) Say(text string) {
	s.Said = append(s.Said, text)
	if s.Out != nil {
		fmt.Fprintln(s.Out, text)
	}
}
