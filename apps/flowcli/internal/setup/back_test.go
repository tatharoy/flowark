package setup

import (
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
)

func TestShouldGoBackFromTheWayToTheQuestionBeforeIt(t *testing.T) {
	a := dockerAnswers()
	a["target.where"] = prompt.Seq{"cloud", "local"}
	a["target"] = prompt.Seq{"<back>", "docker"}
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if got := strings.Join(r.script.Asked[:4], ","); got != "target.where,target,target.where,target" {
		t.Fatalf("asked %v", r.script.Asked[:4])
	}
	if r.ctx.State.Str("target") != "docker" || r.ctx.State.Str("target.where") != "local" {
		t.Fatalf("answers = %v", r.ctx.State.Answers)
	}
}

func TestShouldPreselectTheEarlierAnswerAfterGoingBack(t *testing.T) {
	a := dockerAnswers()
	a["target.where"] = prompt.Seq{"cloud", "cloud"}
	a["target"] = prompt.Seq{"<back>", "<back>", "docker"}
	r := newRig(t, a)
	// the second time "where" is asked it must offer the cloud again, because that was the answer before going back
	_ = r.run()
	if r.script.Questions["target.where"].Default != "cloud" {
		t.Fatalf("default = %q", r.script.Questions["target.where"].Default)
	}
}

func TestShouldGoBackFromTheVersionToTheWayToRunSkippingTheCheck(t *testing.T) {
	a := dockerAnswers()
	a["version"] = prompt.Seq{"<back>", "release"}
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if got := strings.Join(r.script.Asked[:6], ","); got != "target.where,target,version,target.where,target,version" {
		t.Fatalf("asked %v", r.script.Asked[:6])
	}
	if !r.ctx.State.IsDone("finish") {
		t.Fatalf("setup must still finish: %v", r.ctx.State.Done)
	}
}

func TestShouldNotOfferBackOnTheFirstQuestionButOnTheRest(t *testing.T) {
	r := newRig(t, dockerAnswers())
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.script.Questions["target.where"].AllowBack {
		t.Error("the first question of setup cannot go back")
	}
	for _, id := range []string{"target", "version", "secrets.store", "security.cors", "security.seed", "ai.enabled"} {
		if !r.script.Questions[id].AllowBack {
			t.Errorf("%s should offer a way back", id)
		}
	}
}

func TestShouldGoBackInsideTheAiQuestionsWithoutLosingTheEarlierSteps(t *testing.T) {
	a := aiAnswers(nil)
	a["ai.tools.monitoring"] = prompt.Seq{"<back>", []string{}}
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	countAi := 0
	for _, id := range r.script.Asked {
		if id == "ai.enabled" {
			countAi++
		}
	}
	if countAi != 2 {
		t.Fatalf("the AI step starts over from its first question: asked ai.enabled %d times", countAi)
	}
	if r.asked("security.cors") && strings.Count(strings.Join(r.script.Asked, ","), "security.cors") != 1 {
		t.Errorf("the steps before the AI step must not be asked again: %v", r.script.Asked)
	}
}
