package prompt

import (
	"errors"
	"fmt"
	"io"
	"os"
	"strings"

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

// label is the short text of a choice. Long explanations belong in the question, not next to every choice.
func label(o Option) string {
	l := o.Label
	if o.Disabled {
		l += " (coming soon)"
	}
	return l
}

const backLabel = "← Back"

func (t Terminal) Select(q Question) (string, error) {
	value := q.Default
	var opts []huh.Option[string]
	for i, o := range q.Options {
		opts = append(opts, huh.NewOption(fmt.Sprintf("%c) %s", 'a'+i, label(o)), o.Value))
	}
	if q.AllowBack {
		opts = append(opts, huh.NewOption(backLabel, BackValue))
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
	if err := wrap(huh.NewForm(huh.NewGroup(sel)).Run()); err != nil {
		return "", err
	}
	if value == BackValue {
		return "", ErrBack
	}
	return value, nil
}

// MultiSelect asks for several choices one at a time: Enter chooses the highlighted one and the list comes back without it, so
// another can be added; Enter on the last line ("None of these" or "Done") moves on. No key other than the arrows and Enter is needed.
func (t Terminal) MultiSelect(q Question) ([]string, error) {
	var picked []string
	names := map[string]string{}
	for {
		var opts []huh.Option[string]
		i := 0
		for _, o := range q.Options {
			if contains(picked, o.Value) {
				continue
			}
			names[o.Value] = o.Label
			opts = append(opts, huh.NewOption(fmt.Sprintf("%c) %s", 'a'+i, label(o)), o.Value))
			i++
		}
		finish := "None of these"
		if len(picked) > 0 {
			var chosen []string
			for _, v := range picked {
				chosen = append(chosen, names[v])
			}
			finish = "Done. Chosen: " + strings.Join(chosen, ", ")
		}
		opts = append(opts, huh.NewOption(finish, doneValue))
		if q.AllowBack {
			opts = append(opts, huh.NewOption(backLabel, BackValue))
		}
		help := "Press Enter to choose the highlighted tool. The list comes back so you can add another; choose the last line when you are done."
		if q.Help != "" {
			help = q.Help + " " + help
		}
		value := ""
		sel := huh.NewSelect[string]().Title(q.Title).Description(help).Options(opts...).Value(&value)
		if err := wrap(huh.NewForm(huh.NewGroup(sel)).Run()); err != nil {
			return nil, err
		}
		switch value {
		case BackValue:
			return nil, ErrBack
		case doneValue, "":
			return picked, nil
		}
		picked = append(picked, value)
	}
}

const doneValue = "__done__"

func contains(list []string, v string) bool {
	for _, x := range list {
		if x == v {
			return true
		}
	}
	return false
}

func hint(q Question) string {
	if !q.AllowBack {
		return q.Help
	}
	back := "Type " + BackText + " to go back."
	if q.Help == "" {
		return back
	}
	return q.Help + " " + back
}

func validateOrBack(q Question) func(string) error {
	return func(v string) error {
		if q.AllowBack && strings.TrimSpace(v) == BackText {
			return nil
		}
		if q.Validate != nil {
			return q.Validate(v)
		}
		return nil
	}
}

func (t Terminal) Input(q Question) (string, error) {
	value := q.Default
	in := huh.NewInput().Title(q.Title).Description(hint(q)).Value(&value).Validate(validateOrBack(q))
	if err := wrap(huh.NewForm(huh.NewGroup(in)).Run()); err != nil {
		return "", err
	}
	if q.AllowBack && strings.TrimSpace(value) == BackText {
		return "", ErrBack
	}
	return value, nil
}

func (t Terminal) Password(q Question) (string, error) {
	var value string
	in := huh.NewInput().Title(q.Title).Description(hint(q)).EchoMode(huh.EchoModePassword).Value(&value).Validate(validateOrBack(q))
	if err := wrap(huh.NewForm(huh.NewGroup(in)).Run()); err != nil {
		return "", err
	}
	if q.AllowBack && strings.TrimSpace(value) == BackText {
		return "", ErrBack
	}
	return value, nil
}

func (t Terminal) Confirm(q Question) (bool, error) {
	if q.AllowBack {
		answer := "yes"
		sel := huh.NewSelect[string]().Title(q.Title).Description(q.Help).Options(
			huh.NewOption("a) Yes", "yes"), huh.NewOption("b) No", "no"), huh.NewOption(backLabel, BackValue),
		).Value(&answer)
		if err := wrap(huh.NewForm(huh.NewGroup(sel)).Run()); err != nil {
			return false, err
		}
		if answer == BackValue {
			return false, ErrBack
		}
		return answer == "yes", nil
	}
	value := true
	c := huh.NewConfirm().Title(q.Title).Description(q.Help).Value(&value)
	if err := wrap(huh.NewForm(huh.NewGroup(c)).Run()); err != nil {
		return false, err
	}
	return value, nil
}

func (t Terminal) Say(text string) { fmt.Fprintln(t.out(), text) }
