package cli

import "strings"

var letters = map[rune][5]string{
	'F': {"#####", "#    ", "#### ", "#    ", "#    "},
	'L': {"#    ", "#    ", "#    ", "#    ", "#####"},
	'O': {"#####", "#   #", "#   #", "#   #", "#####"},
	'W': {"#   #", "#   #", "# # #", "# # #", " # # "},
	'C': {"#####", "#    ", "#    ", "#    ", "#####"},
	'I': {"#####", "  #  ", "  #  ", "  #  ", "#####"},
}

// Banner is the welcome shown when setup starts: the name in block letters, two lines about Flowark and flowcli, and where
// the project's README lives.
func Banner(home string) []string {
	var lines []string
	for row := 0; row < 5; row++ {
		var parts []string
		for _, r := range "FLOWCLI" {
			parts = append(parts, letters[r][row])
		}
		lines = append(lines, strings.TrimRight(strings.Join(parts, "  "), " "))
	}
	lines = append(lines,
		"",
		"Welcome to flowcli.",
		"Flowark links you straight to the right logs, traces and dashboards for every system a request went through.",
		"flowcli sets it up with you, one question at a time, and remembers your answers if you stop.",
		"More about Flowark: "+home,
		"At any question: choose \u2190 Back to go back, or press Ctrl+C to stop: your answers are saved.",
	)
	return lines
}
