// Package setup grants the tv-freedom app the things Android TV has no
// on-screen switch for. Each step is one shell command, is safe to repeat,
// and is checked afterwards by reading the setting back.
package setup

import (
	"fmt"
	"io"
	"regexp"
	"strings"
)

// App is the tv-freedom app on the TV.
const App = "org.tvfreedom.core"

// Shell runs a shell command on the device.
type Shell interface {
	Shell(cmd string) (string, error)
}

// Step is one grant.
type Step struct {
	Name  string   // what the owner gets, in plain words
	Run   []string // commands to run, in order
	Check string   // command whose output proves it worked
	Want  string   // text the check must contain
}

// Steps are the grants, in the order they are made.
var Steps = []Step{
	{
		Name: "Mic button opens tv-freedom's assistant",
		Run:  []string{"cmd role add-role-holder android.app.role.ASSISTANT " + App, "pm grant " + App + " android.permission.RECORD_AUDIO"},
		// The role shows up here on every Android version; older ones have no command to list role holders.
		Check: "settings get secure assistant",
		Want:  App + "/",
	},
	{
		Name:  "One-press installs from Get apps",
		Run:   []string{"appops set " + App + " REQUEST_INSTALL_PACKAGES allow"},
		Check: "appops get " + App + " REQUEST_INSTALL_PACKAGES",
		Want:  "allow",
	},
	{
		Name: "tv-freedom screensaver",
		Run: []string{
			"settings put secure screensaver_components " + App + "/" + App + ".dream.AmbientDream",
			"settings put secure screensaver_enabled 1",
			"settings put secure screensaver_activate_on_sleep 1",
		},
		Check: "settings get secure screensaver_components",
		Want:  App + ".dream.AmbientDream",
	},
	{
		Name:  "Music controls on the screensaver",
		Run:   []string{"cmd notification allow_listener " + App + "/" + App + ".dream.MediaListener"},
		Check: "settings get secure enabled_notification_listeners",
		Want:  App + ".dream.MediaListener",
	},
	{
		// Android compiles a sideloaded app little by little as it is used.
		// Doing all of it now makes the first minutes as smooth as the rest.
		Name:  "Home screen compiled for this TV",
		Run:   []string{"cmd package compile -m speed -f " + App},
		Check: "dumpsys package " + App,
		Want:  "status=speed",
	},
	{
		Name:  "Cutting apps off from the internet",
		Run:   []string{"appops set " + App + " ACTIVATE_VPN allow"},
		Check: "appops get " + App + " ACTIVATE_VPN",
		Want:  "allow",
	},
	{
		// Lets Settings flip the TV's Private DNS switch, which is how ads
		// and trackers are refused for every app at once.
		Name:  "Blocking ads and trackers",
		Run:   []string{"pm grant " + App + " android.permission.WRITE_SECURE_SETTINGS"},
		Check: "dumpsys package " + App,
		Want:  "android.permission.WRITE_SECURE_SETTINGS: granted=true",
	},
}

// Result is how one step went.
type Result struct {
	Step Step
	OK   bool
	Why  string
}

// Run makes every grant and reports each one. It stops only if the app is
// not installed: one failed grant does not hold back the others.
func Run(sh Shell, out io.Writer) ([]Result, error) {
	path, err := sh.Shell("pm path " + App)
	if err != nil || !strings.Contains(path, "package:") {
		return nil, fmt.Errorf("tv-freedom is not installed on this TV. Install it first")
	}
	var results []Result
	for _, s := range Steps {
		r := Result{Step: s, OK: true}
		for _, c := range s.Run {
			if o, err := sh.Shell(c); err != nil {
				r.OK, r.Why = false, firstLine(o, err)
				break
			}
		}
		if r.OK {
			got, err := sh.Shell(s.Check)
			if err != nil || !strings.Contains(got, s.Want) {
				r.OK, r.Why = false, "the TV did not keep the setting"
			}
		}
		mark := "ok  "
		if !r.OK {
			mark = "FAIL"
		}
		fmt.Fprintf(out, "  %s  %s\n", mark, s.Name)
		if !r.OK {
			fmt.Fprintf(out, "        %s\n", r.Why)
		}
		results = append(results, r)
	}
	return results, nil
}

var pkgName = regexp.MustCompile(`^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$`)

// AlwaysOnVPN makes a VPN app start with the TV and reconnect by itself, or
// turns that off when pkg is "off". Android TV has this setting but shows no
// screen for it. It takes effect at the next restart.
//
// Android runs one VPN at a time: an always-on VPN replaces tv-freedom's
// cut-off, and the other way round.
func AlwaysOnVPN(sh Shell, pkg string) error {
	if pkg == "off" {
		for _, c := range []string{"settings delete secure always_on_vpn_app", "settings delete secure always_on_vpn_lockdown"} {
			if o, err := sh.Shell(c); err != nil {
				return fmt.Errorf("%s", firstLine(o, err))
			}
		}
		return nil
	}
	if !pkgName.MatchString(pkg) || len(pkg) > 255 {
		return fmt.Errorf("%q is not a package name", pkg)
	}
	if path, err := sh.Shell("pm path " + pkg); err != nil || !strings.Contains(path, "package:") {
		return fmt.Errorf("%s is not installed on this TV", pkg)
	}
	// Without this the app would be stopped at its first start by a prompt the TV may not be able to show.
	for _, c := range []string{
		"appops set " + pkg + " ACTIVATE_VPN allow",
		"settings put secure always_on_vpn_lockdown 0",
		"settings put secure always_on_vpn_app " + pkg,
	} {
		if o, err := sh.Shell(c); err != nil {
			return fmt.Errorf("%s", firstLine(o, err))
		}
	}
	got, err := sh.Shell("settings get secure always_on_vpn_app")
	if err != nil || strings.TrimSpace(got) != pkg {
		return fmt.Errorf("the TV did not keep the setting")
	}
	return nil
}

func firstLine(out string, err error) string {
	if s := strings.TrimSpace(out); s != "" {
		return strings.SplitN(s, "\n", 2)[0]
	}
	if err != nil {
		return err.Error()
	}
	return "no answer from the TV"
}
