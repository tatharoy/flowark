package setup

import (
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/prereq"
)

func TestShouldOfferToInstallWhenTheToolIsTooOld(t *testing.T) {
	a := dockerAnswers()
	a["prereq.install.docker"] = true
	r := newRig(t, a)
	r.tools.canInstall["docker"] = true
	r.tools.status["docker"] = prereq.Status{Found: true, Outdated: true, Version: "20", Detail: "Docker 20 is too old."}
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if len(r.tools.installed) != 1 || !r.said("too old") {
		t.Fatalf("installed %v, said %v", r.tools.installed, r.script.Said)
	}
}

func TestShouldNotOfferToInstallWhatOnlyNeedsStarting(t *testing.T) {
	a := dockerAnswers()
	a["prereq.again.docker"] = "skip"
	r := newRig(t, a)
	r.tools.canInstall["docker"] = true
	r.tools.status["docker"] = prereq.Status{Found: true, Detail: "Docker is installed but not running."}
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.asked("prereq.install.docker") {
		t.Error("starting Docker is enough")
	}
}
