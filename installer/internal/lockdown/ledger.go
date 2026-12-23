// Package lockdown reads and reverts what the TV app's "Lock down this TV"
// page changed.
//
// The app writes every change to a file on the TV before it makes it: what
// was changed and what it was before. This package holds the same rules as
// the app (core/.../tv/Ledger.kt), so a computer can put everything back
// when the app is gone or cannot open. testdata/cases.txt pins those rules.
package lockdown

import (
	"errors"
	"fmt"
	"regexp"
	"strings"
)

// File is where the app keeps its record on the TV.
const File = "/data/local/tmp/tvf-lockdown"

// Unset is how a setting that has no value is written.
const Unset = "null"

// Kinds of change.
const (
	Setting    = "setting"    // one value in Android's settings
	List       = "list"       // one entry taken out of a ':' separated setting
	Op         = "op"         // an app-op: installing apps, seeing which apps are used
	Permission = "permission" // a runtime permission taken back
	Listener   = "listener"   // notification access taken back
)

// Change is one thing the page changed.
type Change struct {
	Item   string // the row on the page it belongs to
	Kind   string
	Target string // settings namespace, or package
	Name   string // setting, app-op, permission or component
	Before string
	After  string
}

var (
	word      = regexp.MustCompile(`^[A-Za-z0-9_.]+$`)
	component = regexp.MustCompile(`^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$`)
	namespace = map[string]bool{"global": true, "secure": true, "system": true}
	opModes   = map[string]bool{"allow": true, "ignore": true, "deny": true, "default": true, "foreground": true}
)

// Valid reports whether a change is one this version understands and can put
// into a shell command.
func (c Change) Valid() bool {
	for _, s := range []string{c.Item, c.Before, c.After} {
		if s == "" || strings.ContainsAny(s, "\t\r\n") {
			return false
		}
	}
	switch c.Kind {
	case Setting, List:
		return namespace[c.Target] && word.MatchString(c.Name)
	case Op:
		return word.MatchString(c.Target) && word.MatchString(c.Name) && opModes[c.Before] && opModes[c.After]
	case Permission:
		return word.MatchString(c.Target) && word.MatchString(c.Name)
	case Listener:
		return word.MatchString(c.Target) && component.MatchString(c.Name)
	}
	return false
}

// String writes a change as one line of the file.
func (c Change) String() string {
	return strings.Join([]string{"1", c.Item, c.Kind, c.Target, c.Name, c.Before, c.After}, "\t")
}

// Parse reads the file. A line it does not understand is an error: leaving
// one out silently would mean a change nobody can find again.
func Parse(text string) ([]Change, error) {
	var out []Change
	for _, line := range strings.Split(text, "\n") {
		line = strings.TrimRight(line, "\r")
		if line == "" {
			continue
		}
		f := strings.Split(line, "\t")
		if len(f) != 7 || f[0] != "1" {
			return nil, fmt.Errorf("could not read this line of %s: %q", File, line)
		}
		c := Change{Item: f[1], Kind: f[2], Target: f[3], Name: f[4], Before: f[5], After: f[6]}
		if !c.Valid() {
			return nil, fmt.Errorf("could not read this line of %s: %q", File, line)
		}
		out = append(out, c)
	}
	return out, nil
}

// Quote makes s one word for the TV's shell.
func Quote(s string) string { return "'" + strings.ReplaceAll(s, "'", `'\''`) + "'" }

func put(c Change, value string) string {
	if value == Unset {
		return "settings delete " + c.Target + " " + c.Name
	}
	return "settings put " + c.Target + " " + c.Name + " " + Quote(value)
}

// Read is the command that shows the present value.
func (c Change) Read() string {
	switch c.Kind {
	case Setting, List:
		return "settings get " + c.Target + " " + c.Name
	case Op:
		return "appops get " + c.Target + " " + c.Name
	case Permission:
		return "dumpsys package " + c.Target
	default:
		return "settings get secure enabled_notification_listeners"
	}
}

// Undo is the command that puts a change back, given the present value of the
// setting. Empty when there is nothing left to do. Only a List looks at it:
// other entries may have come or gone since, and those stay.
func (c Change) Undo(now string) string {
	switch c.Kind {
	case Setting:
		return put(c, c.Before)
	case List:
		if strings.TrimSpace(now) == "" {
			now = Unset
		}
		if now == c.After {
			return put(c, c.Before)
		}
		value := now
		for _, e := range missing(c.Before, c.After) {
			if value == Unset {
				value = e
			} else if !contains(strings.Split(value, ":"), e) {
				value += ":" + e
			}
		}
		if value == now {
			return ""
		}
		return put(c, value)
	case Op:
		return "appops set " + c.Target + " " + c.Name + " " + c.Before
	case Permission:
		return "pm grant " + c.Target + " " + c.Name
	case Listener:
		return "cmd notification allow_listener " + Quote(c.Name)
	}
	return ""
}

// missing lists the entries of before that are not in after.
func missing(before, after string) []string {
	var out []string
	left := strings.Split(after, ":")
	for _, e := range strings.Split(before, ":") {
		if e != "" && e != Unset && !contains(left, e) {
			out = append(out, e)
		}
	}
	return out
}

func contains(list []string, s string) bool {
	for _, x := range list {
		if x == s {
			return true
		}
	}
	return false
}

// Shell runs a shell command on the device.
type Shell interface {
	Shell(cmd string) (string, error)
}

// Load reads the record from the TV. A TV without one has no changes.
func Load(sh Shell) ([]Change, error) {
	out, err := sh.Shell("cat " + File + " 2>/dev/null || true")
	if err != nil {
		return nil, err
	}
	return Parse(out)
}

// Undo puts back the changes of the named items, or all of them, newest
// first. The record keeps whatever could not be put back.
func Undo(sh Shell, items ...string) (done []Change, err error) {
	all, err := Load(sh)
	if err != nil {
		return nil, err
	}
	pick := map[string]bool{}
	for _, i := range items {
		pick[i] = true
	}
	var left []Change
	var problems []string
	for i := len(all) - 1; i >= 0; i-- {
		c := all[i]
		if len(pick) > 0 && !pick[c.Item] {
			left = append([]Change{c}, left...)
			continue
		}
		if why := undoOne(sh, c); why != "" {
			left = append([]Change{c}, left...)
			problems = append(problems, c.Name+": "+why)
			continue
		}
		done = append(done, c)
	}
	if len(done) > 0 {
		if err := save(sh, left); err != nil {
			return done, err
		}
	}
	if len(problems) > 0 {
		return done, errors.New("could not put back " + strings.Join(problems, "; "))
	}
	return done, nil
}

func undoOne(sh Shell, c Change) string {
	now := ""
	if c.Kind == List {
		out, err := sh.Shell(c.Read())
		if err != nil {
			return "the TV did not say what it is now"
		}
		now = strings.TrimSpace(out)
	}
	cmd := c.Undo(now)
	if cmd == "" {
		return ""
	}
	if out, err := sh.Shell(cmd); err != nil {
		if s := strings.TrimSpace(out); s != "" {
			return strings.SplitN(s, "\n", 2)[0]
		}
		return err.Error()
	}
	return ""
}

func save(sh Shell, list []Change) error {
	cmd := "rm -f " + File
	if len(list) > 0 {
		var lines []string
		for _, c := range list {
			lines = append(lines, Quote(c.String()))
		}
		cmd = `printf '%s\n' ` + strings.Join(lines, " ") + " > " + File
	}
	_, err := sh.Shell(cmd)
	return err
}
