// Package debloat turns off unwanted packages on an Android TV and can always
// turn them back on.
//
// Rules it never breaks:
//
//   - Allow-list only. A package is touched only if the catalog names it.
//     Anything unknown is left alone.
//   - Reversible only. Packages are disabled for the current user with
//     `pm disable-user`, never deleted, and every change is written to a
//     journal before it is made.
//   - The TV must stay usable: a home screen, the keyboard in use, the remote
//     service, the system web engine and ADB itself are never turned off.
//   - Every run is a trial. The TV itself turns everything back on when the
//     timer runs out, unless the owner confirms.
package debloat

import (
	"fmt"
	"regexp"
	"strings"
)

// Shell runs a shell command on the device.
type Shell interface {
	Shell(cmd string) (string, error)
}

// State is what debloat needs to know about the TV before planning.
type State struct {
	Installed map[string]bool
	Disabled  map[string]bool
	// Home is the package that currently answers the Home button.
	Home string
	// Homes are the enabled home screens, without the system fallback.
	Homes []string
	// IME is the package of the keyboard in use.
	IME string
	// Assistant is the package of the default assistant, if any.
	Assistant string
}

const (
	cmdPackages = "pm list packages"
	cmdDisabled = "pm list packages -d"
	cmdHomes    = "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME"
	cmdHome     = "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME"
	cmdIME      = "settings get secure default_input_method"
	cmdAssist   = "settings get secure assistant"
)

// fallbackHomes are placeholders Android shows when no real home screen is
// left. They do not count as a home screen.
var fallbackHomes = map[string]bool{
	"com.android.tv.settings": true,
	"com.android.settings":    true,
	"android":                 false, // the chooser: a real home still exists behind it
}

var pkgName = regexp.MustCompile(`^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$`)

// ValidPackage reports whether s is safe to pass to a shell command as a
// package name.
func ValidPackage(s string) bool { return len(s) < 256 && pkgName.MatchString(s) }

// ReadState reads the TV. It changes nothing.
func ReadState(sh Shell) (*State, error) {
	out, err := sh.Shell(cmdPackages)
	if err != nil {
		return nil, fmt.Errorf("list packages: %w", err)
	}
	st := &State{Installed: parsePackages(out)}
	if len(st.Installed) == 0 {
		return nil, fmt.Errorf("the TV returned an empty package list")
	}
	out, err = sh.Shell(cmdDisabled)
	if err != nil {
		return nil, fmt.Errorf("list disabled packages: %w", err)
	}
	st.Disabled = parsePackages(out)

	out, err = sh.Shell(cmdHomes)
	if err != nil {
		return nil, fmt.Errorf("list home screens: %w", err)
	}
	for _, p := range parseComponents(out) {
		if _, fallback := fallbackHomes[p]; !fallback {
			st.Homes = append(st.Homes, p)
		}
	}
	out, err = sh.Shell(cmdHome)
	if err != nil {
		return nil, fmt.Errorf("resolve home screen: %w", err)
	}
	if c := parseComponents(out); len(c) > 0 {
		st.Home = c[0]
	}
	// The keyboard and the assistant are guarded by name, so a plan is only
	// made when both could be read. Guessing "none" here would let the
	// keyboard in use be turned off.
	if st.IME, err = readComponent(sh, cmdIME, "keyboard"); err != nil {
		return nil, err
	}
	if st.Assistant, err = readComponent(sh, cmdAssist, "assistant"); err != nil {
		return nil, err
	}
	return st, nil
}

// readComponent reads a setting that names a component. Unset settings read
// as "null" or empty, and both mean none. Anything else must be a component.
func readComponent(sh Shell, cmd, what string) (string, error) {
	out, err := sh.Shell(cmd)
	if err != nil {
		return "", fmt.Errorf("could not read which %s the TV uses, so nothing was planned: %w", what, err)
	}
	v := strings.TrimSpace(out)
	if v == "" || v == "null" {
		return "", nil
	}
	pkg := componentPackage(v)
	if pkg == "" {
		return "", fmt.Errorf("could not understand which %s the TV uses (%q), so nothing was planned", what, firstLine(v, nil))
	}
	return pkg, nil
}

func parsePackages(out string) map[string]bool {
	m := map[string]bool{}
	for _, line := range strings.Split(out, "\n") {
		if p, ok := strings.CutPrefix(strings.TrimSpace(line), "package:"); ok && ValidPackage(p) {
			m[p] = true
		}
	}
	return m
}

// parseComponents returns the packages of every "pkg/activity" line, in order,
// without duplicates.
func parseComponents(out string) []string {
	var pkgs []string
	seen := map[string]bool{}
	for _, line := range strings.Split(out, "\n") {
		line = strings.TrimSpace(line)
		if strings.ContainsAny(line, " =:") {
			continue
		}
		p := componentPackage(line)
		if p != "" && !seen[p] {
			seen[p] = true
			pkgs = append(pkgs, p)
		}
	}
	return pkgs
}

// componentPackage returns the package of "pkg/activity", or "" if s is not one.
func componentPackage(s string) string {
	s = strings.TrimSpace(s)
	pkg, _, ok := strings.Cut(s, "/")
	if !ok || !(ValidPackage(pkg) || pkg == "android") {
		return ""
	}
	return pkg
}

// critical packages are never turned off, whatever the catalog says.
var critical = map[string]bool{
	"android":                                 true,
	"com.android.systemui":                    true,
	"com.android.settings":                    true,
	"com.android.tv.settings":                 true,
	"com.android.shell":                       true,
	"com.android.packageinstaller":            true,
	"com.google.android.packageinstaller":     true,
	"com.android.permissioncontroller":        true,
	"com.google.android.permissioncontroller": true,
	"com.android.webview":                     true,
	"com.google.android.webview":              true,
	"com.android.bluetooth":                   true,
	"com.android.inputdevices":                true,
	"com.android.keychain":                    true,
	"com.android.se":                          true,
	"com.google.android.ext.services":         true,
	"com.android.ext.services":                true,
	"com.google.android.modulemetadata":       true,
	"com.google.android.tv.remote.service":    true,
	"com.google.android.tungsten.setupwraith": true,
	"org.tvfreedom.core":                      true,
	// Owners of real sets report boot loops after turning these off.
	"com.android.location.fused":    true,
	"com.android.sdksandbox":        true,
	"com.google.android.sdksandbox": true,
}

var criticalPrefixes = []string{
	"com.android.providers.",
	"com.google.android.providers.",
	"com.android.networkstack",
	"com.google.android.networkstack",
	"com.android.internal.",
}

// IsCritical reports whether turning pkg off could leave the TV unusable.
func IsCritical(pkg string) bool {
	if critical[pkg] {
		return true
	}
	for _, p := range criticalPrefixes {
		if strings.HasPrefix(pkg, p) {
			return true
		}
	}
	return false
}
