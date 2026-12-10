package prompt

import (
	"errors"
	"testing"
)

func opts() []Option {
	return []Option{{Value: "a", Label: "a"}, {Value: "b", Label: "b"}, {Value: "off", Label: "off", Disabled: true}}
}

func TestShouldAnswerFromTheScriptAndRecordTheQuestions(t *testing.T) {
	s := &Scripted{Answers: map[string]any{"q": "b"}}
	got, err := s.Select(Question{ID: "q", Title: "T", Options: opts()})
	if err != nil || got != "b" {
		t.Fatalf("%q %v", got, err)
	}
	if s.Questions["q"].Title != "T" || len(s.Asked) != 1 {
		t.Fatalf("recorded %v %v", s.Questions, s.Asked)
	}
}

func TestShouldRefuseAChoiceThatIsNotAnOptionOrNotAvailable(t *testing.T) {
	s := &Scripted{Answers: map[string]any{"q": "zzz", "d": "off"}}
	if _, err := s.Select(Question{ID: "q", Options: opts()}); err == nil {
		t.Error("an unknown choice must fail")
	}
	if _, err := s.Select(Question{ID: "d", Options: opts()}); err == nil {
		t.Error("a choice that is not available yet must fail")
	}
}

func TestShouldWalkThroughASequenceOfAnswersAndRepeatTheLast(t *testing.T) {
	s := &Scripted{Answers: map[string]any{"q": Seq{"a", "b"}}}
	var got []string
	for i := 0; i < 3; i++ {
		v, err := s.Select(Question{ID: "q", Options: opts()})
		if err != nil {
			t.Fatal(err)
		}
		got = append(got, v)
	}
	if got[0] != "a" || got[1] != "b" || got[2] != "b" {
		t.Fatalf("got %v", got)
	}
}

func TestShouldGoBackOnlyWhereBackIsAllowed(t *testing.T) {
	s := &Scripted{Answers: map[string]any{"q": "<back>"}}
	if _, err := s.Select(Question{ID: "q", Options: opts(), AllowBack: true}); !errors.Is(err, ErrBack) {
		t.Fatalf("err = %v, want ErrBack", err)
	}
	if _, err := s.Select(Question{ID: "q", Options: opts()}); err == nil || errors.Is(err, ErrBack) {
		t.Fatalf("the first question cannot go back: %v", err)
	}
	for name, ask := range map[string]func() error{
		"input":    func() error { _, e := s.Input(Question{ID: "q", AllowBack: true}); return e },
		"password": func() error { _, e := s.Password(Question{ID: "q", AllowBack: true}); return e },
		"confirm":  func() error { _, e := s.Confirm(Question{ID: "q", AllowBack: true}); return e },
		"multi":    func() error { _, e := s.MultiSelect(Question{ID: "q", AllowBack: true}); return e },
	} {
		if err := ask(); !errors.Is(err, ErrBack) {
			t.Errorf("%s: err = %v, want ErrBack", name, err)
		}
	}
}

func TestShouldValidateScriptedTextAnswers(t *testing.T) {
	s := &Scripted{Answers: map[string]any{"q": "no"}}
	_, err := s.Input(Question{ID: "q", Validate: func(v string) error {
		if v != "yes" {
			return errors.New("say yes")
		}
		return nil
	}})
	if err == nil {
		t.Fatal("a failing validation must fail the scripted answer")
	}
}

func TestShouldTakeAListOrACommaSeparatedStringForAMultiSelect(t *testing.T) {
	s := &Scripted{Answers: map[string]any{"l": []string{"a", "b"}, "m": []any{"a"}, "c": "a,b", "e": ""}}
	for id, want := range map[string]int{"l": 2, "m": 1, "c": 2, "e": 0} {
		got, err := s.MultiSelect(Question{ID: id})
		if err != nil || len(got) != want {
			t.Errorf("%s: %v %v", id, got, err)
		}
	}
}
