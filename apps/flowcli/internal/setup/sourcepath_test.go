package setup

import (
	"path/filepath"
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
)

func sourceAnswers() map[string]any {
	a := dockerAnswers()
	a["version"] = "source"
	return a
}

func TestShouldAskWhereTheSourceCodeIsWhenBuildingFromSource(t *testing.T) {
	a := sourceAnswers()
	a["version.sourcepath"] = "/home/me/flowark"
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	q := r.script.Questions["version.sourcepath"]
	if !strings.Contains(q.Title, "Where is the Flowark source code") || !strings.Contains(q.Help, "docker-compose.yml") {
		t.Errorf("question: %+v", q)
	}
	if filepath.ToSlash(r.ctx.State.Str("version.sourcepath")) != "/home/me/flowark" {
		t.Errorf("answers = %v", r.ctx.State.Answers)
	}
}

func TestShouldSuggestTheFolderFoundFromWhereFlowcliWasStarted(t *testing.T) {
	a := sourceAnswers()
	a["version.sourcepath"] = "/work/flowark"
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.script.Questions["version.sourcepath"].Default != "/work/flowark" {
		t.Errorf("default = %q", r.script.Questions["version.sourcepath"].Default)
	}
}

func TestShouldNotAskForTheSourceFolderForTheReleasedImages(t *testing.T) {
	r := newRig(t, dockerAnswers())
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.asked("version.sourcepath") {
		t.Error("released images need no source code")
	}
}

func TestShouldRefuseAFolderThatIsNotTheFlowarkSource(t *testing.T) {
	a := sourceAnswers()
	a["version.sourcepath"] = "/home/me/other"
	r := newRig(t, a)
	r.ctx.Env.HasFile = func(path string) bool { return !strings.Contains(filepath.ToSlash(path), "/home/me/other") }
	err := r.run()
	if err == nil || !strings.Contains(err.Error(), "not the Flowark source folder") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldRefuseAnEmptySourceFolder(t *testing.T) {
	a := sourceAnswers()
	a["version.sourcepath"] = "  "
	r := newRig(t, a)
	if err := r.run(); err == nil || !strings.Contains(err.Error(), "give the folder") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldForgetTheSourceFolderWhenTheReleaseIsChosenInstead(t *testing.T) {
	a := dockerAnswers()
	a["version"] = prompt.Seq{"source", "release"}
	a["version.sourcepath"] = "/home/me/flowark"
	a["mirrors.use"] = prompt.Seq{"<back>", false}
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if got := r.ctx.State.Str("version.sourcepath"); got != "" {
		t.Errorf("the folder of an abandoned source build must not stay: %q", got)
	}
}

func TestShouldPreselectTheEarlierFolderAfterGoingBack(t *testing.T) {
	a := sourceAnswers()
	a["version.sourcepath"] = prompt.Seq{"/home/me/flowark", "/home/me/flowark"}
	a["mirrors.use"] = prompt.Seq{"<back>", false}
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if got := r.script.Questions["version.sourcepath"].Default; filepath.ToSlash(got) != "/home/me/flowark" {
		t.Errorf("the second time the folder is offered again: %q", got)
	}
}

func TestShouldFindTheSourceFolderFromAnyFolderInsideIt(t *testing.T) {
	has := func(p string) bool {
		p = filepath.ToSlash(p)
		return strings.HasPrefix(p, "/work/flowark/") && (strings.HasSuffix(p, "/docker-compose.yml") || strings.HasSuffix(p, "/settings.gradle")) &&
			strings.Count(p, "/") == 3
	}
	if got := filepath.ToSlash(FindSource("/work/flowark/apps/flowcli", has)); got != "/work/flowark" {
		t.Errorf("found %q", got)
	}
	if got := filepath.ToSlash(FindSource("/work/flowark", has)); got != "/work/flowark" {
		t.Errorf("found %q", got)
	}
	if got := FindSource("/somewhere/else", has); got != "" {
		t.Errorf("nothing to find: %q", got)
	}
}
