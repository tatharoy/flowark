package prompt

import (
	"errors"
	"fmt"
	"io"
	"os"

	"github.com/charmbracelet/huh"
)

// Terminal asks in the terminal with huh forms.
type Terminal struct{ Out io.Writer }

func (t Terminal) out() io.Writer {
	if t.Out != nil {
		return t.Out
	}
	return os.Stdout
}

func wrap(err error) error {
	if errors.Is(err, huh.ErrUserAborted) {
		return ErrAborted
	}
	return err
}

func label(o Option) string {
	l := o.Label
	if o.Help != "" {
		l += "  " + o.Help
	}
	if o.Disabled {
		l += " (not available yet)"
	}
	return l
}

func (t Terminal) Select(q Question) (string, error) {
	value := q.Default
	var opts []huh.Option[string]
	for _, o := range q.Options {
		opts = append(opts, huh.NewOption(label(o), o.Value))
	}
	sel := huh.NewSelect[string]().Title(q.Title).Description(q.Help).Options(opts...).Value(&value).
		Validate(func(v string) error {
			for _, o := range q.Options {
				if o.Value == v && o.Disabled {
					return fmt.Errorf("that choice is not available yet: pick another")
				}
			}
			return nil
		})
	return value, wrap(huh.NewForm(huh.NewGroup(sel)).Run())
}

func (t Terminal) MultiSelect(q Question) ([]string, error) {
	var value []string
	var opts []huh.Option[string]
	for _, o := range q.Options {
		opts = append(opts, huh.NewOption(label(o), o.Value))
	}
	ms := huh.NewMultiSelect[string]().Title(q.Title).Description(q.Help).Options(opts...).Value(&value)
	return value, wrap(huh.NewForm(huh.NewGroup(ms)).Run())
}

func (t Terminal) Input(q Question) (string, error) {
	value := q.Default
	in := huh.NewInput().Title(q.Title).Description(q.Help).Value(&value)
	if q.Validate != nil {
		in = in.Validate(q.Validate)
	}
	return value, wrap(huh.NewForm(huh.NewGroup(in)).Run())
}

func (t Terminal) Password(q Question) (string, error) {
	var value string
	in := huh.NewInput().Title(q.Title).Description(q.Help).EchoMode(huh.EchoModePassword).Value(&value)
	if q.Validate != nil {
		in = in.Validate(q.Validate)
	}
	return value, wrap(huh.NewForm(huh.NewGroup(in)).Run())
}

func (t Terminal) Confirm(q Question) (bool, error) {
	value := true
	c := huh.NewConfirm().Title(q.Title).Description(q.Help).Value(&value)
	return value, wrap(huh.NewForm(huh.NewGroup(c)).Run())
}

func (t Terminal) Say(text string) { fmt.Fprintln(t.out(), text) }
