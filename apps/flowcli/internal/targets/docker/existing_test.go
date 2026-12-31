package docker

import (
	"errors"
	"strings"
	"testing"
)

// cmdRunner answers each command from a table keyed by the command text.
type cmdRunner struct {
	answers map[string]string
	errs    map[string]error
	ran     []string
}

func (c *cmdRunner) Run(dir string, argv ...string) error {
	c.ran = append(c.ran, strings.Join(argv, " "))
	return nil
}
func (c *cmdRunner) Output(dir string, argv ...string) (string, error) {
	cmd := strings.Join(argv, " ")
	c.ran = append(c.ran, cmd)
	for prefix, out := range c.answers {
		if strings.HasPrefix(cmd, prefix) {
			return out, c.errs[prefix]
		}
	}
	return "", nil
}

func existingProject(t *testing.T, r *cmdRunner) *Project {
	t.Helper()
	p, _ := newProject(t)
	p.Runner = r
	return p
}

func TestShouldFindTheContainersAndTheDatabaseVolumeOfAnEarlierInstallation(t *testing.T) {
	r := &cmdRunner{answers: map[string]string{
		"docker ps -a --filter label=com.docker.compose.project=flowark --format": "flowark-api-postgres-1 (Exited (143) 5 minutes ago)\nflowark-db-1 (Up 2 hours)\n",
		"docker volume ls": "other_volume\nflowark_pgdata\n",
	}}
	e, err := existingProject(t, r).Existing()
	if err != nil {
		t.Fatal(err)
	}
	if len(e.Containers) != 2 || e.Volume != "flowark_pgdata" || !e.Any() {
		t.Fatalf("existing = %+v", e)
	}
}

func TestShouldNotConfuseAnotherProjectsVolumeWithTheDatabaseVolume(t *testing.T) {
	r := &cmdRunner{answers: map[string]string{"docker volume ls": "flowark-persistent_flowark-persistent-pgdata\nflowark_pgdata_backup\n"}}
	e, _ := existingProject(t, r).Existing()
	if e.Volume != "" || e.Any() {
		t.Fatalf("only the exact volume counts: %+v", e)
	}
}

func TestShouldTreatAMissingDockerAsNothingLeft(t *testing.T) {
	r := &cmdRunner{answers: map[string]string{"docker ps": ""}, errs: map[string]error{"docker ps": errors.New("docker: command not found")}}
	e, err := existingProject(t, r).Existing()
	if err != nil || e.Any() {
		t.Fatalf("%+v %v", e, err)
	}
}

func TestShouldRemoveTheContainersAndKeepTheVolume(t *testing.T) {
	r := &cmdRunner{answers: map[string]string{"docker ps -aq": "abc123\ndef456\n"}}
	if err := existingProject(t, r).Remove(true); err != nil {
		t.Fatal(err)
	}
	joined := strings.Join(r.ran, "\n")
	if !strings.Contains(joined, "docker rm -f -v abc123 def456") || !strings.Contains(joined, "docker network rm flowark_default") {
		t.Errorf("commands:\n%s", joined)
	}
	if strings.Contains(joined, "volume rm") {
		t.Error("the volume must stay")
	}
}

func TestShouldRemoveTheVolumeOnlyWhenTheDataIsNotKept(t *testing.T) {
	r := &cmdRunner{answers: map[string]string{"docker ps -aq": ""}}
	if err := existingProject(t, r).Remove(false); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(strings.Join(r.ran, "\n"), "docker volume rm flowark_pgdata") {
		t.Errorf("commands: %v", r.ran)
	}
	if strings.Contains(strings.Join(r.ran, "\n"), "docker rm -f") {
		t.Error("no containers, nothing to remove")
	}
}

func TestShouldReportAVolumeThatCannotBeRemoved(t *testing.T) {
	r := &cmdRunner{
		answers: map[string]string{"docker ps -aq": "", "docker volume rm": "Error: volume is in use"},
		errs:    map[string]error{"docker volume rm": errors.New("exit status 1")},
	}
	if err := existingProject(t, r).Remove(false); err == nil || !strings.Contains(err.Error(), "in use") {
		t.Fatalf("err = %v", err)
	}
}

func TestShouldIgnoreAVolumeThatIsAlreadyGone(t *testing.T) {
	r := &cmdRunner{
		answers: map[string]string{"docker ps -aq": "", "docker volume rm": "Error response from daemon: get flowark_pgdata: No such volume"},
		errs:    map[string]error{"docker volume rm": errors.New("exit status 1")},
	}
	if err := existingProject(t, r).Remove(false); err != nil {
		t.Fatalf("already gone is fine: %v", err)
	}
}
