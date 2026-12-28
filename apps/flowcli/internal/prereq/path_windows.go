//go:build windows

package prereq

import (
	"strings"

	"golang.org/x/sys/windows/registry"
)

// systemPath reads PATH as it is now: an installer changes the registry, not the environment of a running process.
func systemPath() []string {
	var out []string
	for _, k := range []struct {
		root registry.Key
		path string
	}{
		{registry.LOCAL_MACHINE, `SYSTEM\CurrentControlSet\Control\Session Manager\Environment`},
		{registry.CURRENT_USER, `Environment`},
	} {
		key, err := registry.OpenKey(k.root, k.path, registry.QUERY_VALUE)
		if err != nil {
			continue
		}
		v, _, err := key.GetStringValue("Path")
		_ = key.Close()
		if err != nil {
			continue
		}
		if expanded, err := registry.ExpandString(v); err == nil {
			v = expanded
		}
		for _, d := range strings.Split(v, ";") {
			if d != "" {
				out = append(out, d)
			}
		}
	}
	return out
}
