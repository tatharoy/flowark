package cli

import (
	"path/filepath"
	"testing"
)

func TestShouldRunStartAndStopInTheSourceFolderThatWasGiven(t *testing.T) {
	a := dockerAnswers()
	a["version"] = "source"
	a["version.sourcepath"] = "/work/flowark"
	h := newHarness(t, a)
	if err := h.root("setup"); err != nil {
		t.Fatal(err)
	}
	if err := h.root("start"); err != nil {
		t.Fatal(err)
	}
	if filepath.ToSlash(h.compose.source) != "/work/flowark" {
		t.Errorf("start must build in the saved folder: %q", h.compose.source)
	}
	h.compose.source = ""
	for _, cmd := range []string{"stop", "status", "logs"} {
		if err := h.root(cmd); err != nil {
			t.Fatal(err)
		}
		if filepath.ToSlash(h.compose.source) != "/work/flowark" {
			t.Errorf("%s must use the saved folder: %q", cmd, h.compose.source)
		}
		h.compose.source = ""
	}
}
