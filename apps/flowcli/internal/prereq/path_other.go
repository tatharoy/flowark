//go:build !windows

package prereq

// systemPath: outside Windows the known folders are enough.
func systemPath() []string { return nil }
