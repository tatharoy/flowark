package prereq

import (
	"os"
	"path/filepath"
	"runtime"
	"sort"
	"strings"
)

// Candidates lists the installed copies of a program outside this process's PATH: JAVA_HOME, the PATH as the system has it now (on
// Windows it is read from the registry again) and the folders the usual installers use.
func (OS) Candidates(name string) []string {
	home, _ := os.UserHomeDir()
	exe := name
	if runtime.GOOS == "windows" {
		exe += ".exe"
	}
	var dirs []string
	if name == "java" {
		if j := os.Getenv("JAVA_HOME"); j != "" {
			dirs = append(dirs, filepath.Join(j, "bin"))
		}
	}
	dirs = append(dirs, systemPath()...)
	dirs = append(dirs, knownDirs(runtime.GOOS, name, home, os.Getenv)...)
	var out []string
	for _, d := range dirs {
		p := filepath.Join(strings.Trim(d, `"`), exe)
		if st, err := os.Stat(p); err == nil && !st.IsDir() {
			out = append(out, p)
		}
	}
	return out
}

// knownDirs are the folders winget, Homebrew, apt, dnf and uv's installer put a program in. Newer versions come first.
func knownDirs(goos, name, home string, env func(string) string) []string {
	glob := func(pattern string) []string {
		m, _ := filepath.Glob(pattern)
		sort.Sort(sort.Reverse(sort.StringSlice(m)))
		return m
	}
	var dirs []string
	switch goos {
	case "windows":
		programs, local := env("ProgramFiles"), env("LOCALAPPDATA")
		switch name {
		case "java":
			for _, vendor := range []string{"Eclipse Adoptium", "Java", "Microsoft", "Amazon Corretto", "Zulu"} {
				dirs = append(dirs, glob(filepath.Join(programs, vendor, "*", "bin"))...)
			}
		case "node":
			dirs = append(dirs, filepath.Join(programs, "nodejs"))
		case "uv":
			dirs = append(dirs, filepath.Join(local, "Microsoft", "WinGet", "Links"))
			dirs = append(dirs, glob(filepath.Join(local, "Microsoft", "WinGet", "Packages", "astral-sh.uv*"))...)
			dirs = append(dirs, filepath.Join(home, ".local", "bin"))
		}
	case "darwin":
		if name == "java" {
			dirs = append(dirs, glob("/Library/Java/JavaVirtualMachines/*21*/Contents/Home/bin")...)
		}
		// Homebrew keeps versioned packages out of its bin folder, so they never replace a Java or Node that is there
		for _, prefix := range []string{"/opt/homebrew", "/usr/local"} {
			switch name {
			case "java":
				dirs = append(dirs, prefix+"/opt/openjdk@21/bin")
			case "node":
				dirs = append(dirs, prefix+"/opt/node@24/bin", prefix+"/opt/node/bin")
			}
		}
		dirs = append(dirs, "/opt/homebrew/bin", "/usr/local/bin", filepath.Join(home, ".local", "bin"))
	default:
		if name == "java" {
			dirs = append(dirs, glob("/usr/lib/jvm/*21*/bin")...)
		}
		dirs = append(dirs, "/usr/local/bin", "/usr/bin", filepath.Join(home, ".local", "bin"))
	}
	return dirs
}
