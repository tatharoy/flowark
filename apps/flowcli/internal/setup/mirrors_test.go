package setup

import (
	"strings"
	"testing"

	"github.com/tatharoy/flowark/apps/flowcli/internal/prompt"
)

func TestShouldAskWhetherTheCompanyRequiresItsOwnDownloadSites(t *testing.T) {
	r := newRig(t, dockerAnswers())
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	q := r.script.Questions["mirrors.use"]
	if !strings.Contains(q.Title, "its own download sites") || !strings.Contains(q.Help, "public ones") {
		t.Errorf("question: %+v", q)
	}
	if r.asked("mirrors.groups") {
		t.Error("answering no keeps every public site and asks nothing more")
	}
	for k := range r.ctx.State.Answers {
		if strings.HasPrefix(k, "mirrors.") && k != "mirrors.use" {
			t.Errorf("nothing is replaced, yet %s is saved", k)
		}
	}
}

func TestShouldOnlyOfferTheImageSitesForAReleaseAndEverythingForASourceBuild(t *testing.T) {
	a := dockerAnswers()
	a["mirrors.use"] = true
	a["mirrors.groups"] = []string{}
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if got := strings.Join(values(r.script.Questions["mirrors.groups"].Options), ","); got != "images" {
		t.Errorf("a release only pulls images: %s", got)
	}

	a["version"] = "source"
	a["version.sourcepath"] = "/work/flowark"
	r2 := newRig(t, a)
	if err := r2.run(); err != nil {
		t.Fatal(err)
	}
	if got := strings.Join(values(r2.script.Questions["mirrors.groups"].Options), ","); got != "images,base,packages" {
		t.Errorf("a source build uses all of them: %s", got)
	}
}

func TestShouldAskOnlyAboutTheChosenGroupsAndSaveWhatWasGiven(t *testing.T) {
	a := dockerAnswers()
	a["version"] = "source"
	a["version.sourcepath"] = "/work/flowark"
	a["mirrors.use"] = true
	a["mirrors.groups"] = []string{"base", "packages"}
	a["mirrors.FLOWARK_JAVA_BUILD_IMAGE"] = "art.example.com/docker/eclipse-temurin:21-jdk"
	a["mirrors.FLOWARK_JAVA_RUNTIME_IMAGE"] = ""
	a["mirrors.FLOWARK_NODE_BUILD_IMAGE"] = ""
	a["mirrors.FLOWARK_NGINX_RUNTIME_IMAGE"] = ""
	a["mirrors.FLOWARK_PYTHON_IMAGE"] = "art.example.com/docker/python:3.12-slim"
	a["mirrors.FLOWARK_UV_IMAGE"] = ""
	a["mirrors.FLOWARK_MAVEN_REPO_URL"] = "https://art.example.com/artifactory/maven-all"
	a["mirrors.FLOWARK_GRADLE_DISTRIBUTION_URL"] = ""
	a["mirrors.FLOWARK_NPM_REGISTRY"] = "https://art.example.com/artifactory/api/npm/npm-all"
	a["mirrors.FLOWARK_PYPI_INDEX_URL"] = "https://art.example.com/artifactory/api/pypi/pypi-all/simple"
	a["mirrors.FLOWARK_DTCTL_URL"] = ""
	a["mirrors.FLOWARK_PUP_URL"] = ""
	a["mirrors.FLOWARK_SPLUNKCTL_URL"] = ""
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	s := r.ctx.State
	if s.Str("mirrors.FLOWARK_MAVEN_REPO_URL") != "https://art.example.com/artifactory/maven-all" ||
		s.Str("mirrors.FLOWARK_PYTHON_IMAGE") != "art.example.com/docker/python:3.12-slim" {
		t.Errorf("answers = %v", s.Answers)
	}
	if _, ok := s.Answers["mirrors.FLOWARK_UV_IMAGE"]; ok {
		t.Error("an empty answer keeps the public site and is not saved")
	}
	if r.asked("mirrors.registry") || r.asked("mirrors.FLOWARK_POSTGRES_IMAGE") {
		t.Error("the images group was not chosen, so it is not asked")
	}
}

func TestShouldAskForTheRegistryOfTheReleasedImages(t *testing.T) {
	a := dockerAnswers()
	a["mirrors.use"] = true
	a["mirrors.groups"] = []string{"images"}
	a["mirrors.registry"] = "art.example.com/docker-remote/flowark"
	a["mirrors.FLOWARK_POSTGRES_IMAGE"] = "art.example.com/docker-remote/postgres:17-alpine"
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.ctx.State.Str("mirrors.registry") != "art.example.com/docker-remote/flowark" {
		t.Errorf("answers = %v", r.ctx.State.Answers)
	}
	if !strings.Contains(r.script.Questions["mirrors.registry"].Help, "docker login") {
		t.Error("the person is told to log in to a registry that needs it")
	}
}

func TestShouldRefuseAnAddressThatIsNotOneAndAnImageWithSpaces(t *testing.T) {
	a := dockerAnswers()
	a["version"] = "source"
	a["version.sourcepath"] = "/work/flowark"
	a["mirrors.use"] = true
	a["mirrors.groups"] = []string{"packages"}
	a["mirrors.FLOWARK_MAVEN_REPO_URL"] = "artifactory.example.com/maven"
	r := newRig(t, a)
	if err := r.run(); err == nil || !strings.Contains(err.Error(), "full address") {
		t.Fatalf("err = %v", err)
	}

	b := dockerAnswers()
	b["mirrors.use"] = true
	b["mirrors.groups"] = []string{"images"}
	b["mirrors.registry"] = "https://art.example.com/docker"
	r2 := newRig(t, b)
	if err := r2.run(); err == nil || !strings.Contains(err.Error(), "without https://") {
		t.Fatalf("a registry path has no scheme: %v", err)
	}

	c := dockerAnswers()
	c["mirrors.use"] = true
	c["mirrors.groups"] = []string{"images"}
	c["mirrors.registry"] = ""
	c["mirrors.FLOWARK_POSTGRES_IMAGE"] = "bad image"
	r3 := newRig(t, c)
	if err := r3.run(); err == nil || !strings.Contains(err.Error(), "no spaces") {
		t.Fatalf("an image has no spaces: %v", err)
	}
}

func TestShouldGoBackFromTheDownloadSitesToTheVersion(t *testing.T) {
	a := dockerAnswers()
	a["mirrors.use"] = prompt.Seq{"<back>", false}
	a["version"] = prompt.Seq{"release", "release"}
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	got := strings.Join(r.script.Asked[:6], ",")
	if got != "target.where,target,version,mirrors.use,version,mirrors.use" {
		t.Errorf("asked %v", r.script.Asked[:6])
	}
}

func TestShouldNotAskAboutDownloadSitesForOtherTargets(t *testing.T) {
	a := dockerAnswers()
	a["target"] = "processes"
	a["database.kind"] = "h2"
	r := newRig(t, a)
	if err := r.run(); err != nil {
		t.Fatal(err)
	}
	if r.asked("mirrors.use") {
		t.Error("only the Docker target downloads images and packages for now")
	}
}
