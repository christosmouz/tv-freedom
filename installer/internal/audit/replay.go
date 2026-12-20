package audit

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
)

// Replay serves saved command output from a directory written by
// Options.RawDir, so a report can be rebuilt without the TV.
type Replay struct{ Dir string }

// fileFor maps a command to the raw file name the collector uses.
func fileFor(cmd string) string {
	switch {
	case cmd == "getprop":
		return "getprop"
	case cmd == "pm list packages -f -U":
		return "packages"
	case cmd == "pm list packages -s":
		return "packages_system"
	case cmd == "pm list packages -d":
		return "packages_disabled"
	case cmd == "dumpsys netstats detail":
		return "netstats"
	case cmd == "dumpsys package":
		return "package_dump"
	case cmd == "dumpsys appops":
		return "appops"
	case strings.HasPrefix(cmd, "cmd package resolve-activity"):
		return "home"
	case strings.HasPrefix(cmd, "settings get "):
		f := strings.Fields(cmd)
		return "setting_" + f[len(f)-1]
	}
	return ""
}

// Shell returns the saved output for cmd.
func (r Replay) Shell(cmd string) (string, error) {
	name := fileFor(cmd)
	if name == "" {
		return "", fmt.Errorf("replay: no file for %q", cmd)
	}
	b, err := os.ReadFile(filepath.Join(r.Dir, name+".txt"))
	if err != nil {
		return "", fmt.Errorf("replay: %w", err)
	}
	return string(b), nil
}
