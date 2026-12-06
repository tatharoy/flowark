package cli

import (
	"strings"
	"testing"
)

func TestShouldTellThePersonHowToGoBackAtTheStart(t *testing.T) {
	text := strings.Join(Banner("https://example.com"), "\n")
	if !strings.Contains(text, "← Back") || !strings.Contains(text, "Ctrl+C") {
		t.Errorf("the welcome must say how to go back and how to stop:\n%s", text)
	}
}
