// Command tvf takes an Android TV back from its manufacturer.
package main

import (
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"os"
	"strings"
	"time"

	"github.com/christosmouz/tv-freedom/installer/internal/adb"
	"github.com/christosmouz/tv-freedom/installer/internal/audit"
	"github.com/christosmouz/tv-freedom/installer/internal/debloat"
	"github.com/christosmouz/tv-freedom/installer/internal/lockdown"
	"github.com/christosmouz/tv-freedom/installer/internal/setup"
)

var version = "0.0.0-dev"

const usage = `tvf: take your Android TV back

Usage:
  tvf devices                      list connected TVs
  tvf audit [flags]                read-only privacy report (changes nothing)
  tvf plan [flags]                 show what a debloat would turn off (changes nothing)
  tvf apply [flags]                turn it off, on a trial the TV reverts by itself
  tvf confirm                      keep the changes on trial
  tvf undo [PACKAGE...]            turn back on everything tvf turned off, or just these
  tvf status                       what tvf has turned off on this TV
  tvf setup                        give the tv-freedom app what Android TV has no switch for:
                                   mic button, one-press installs, screensaver, cut-off
  tvf vpn PACKAGE|off              start a VPN app with the TV and keep it connected
                                   (for example com.wireguard.android), or stop doing so
  tvf lockdown                     what the TV app's "Lock down this TV" page has changed
  tvf lockdown undo [ITEM...]      put all of that back, or just these items
  tvf version

Every command takes:
  -connect HOST[:PORT]   connect to a TV over the network first (port 5555 default)
  -s SERIAL              pick a device when more than one is connected

Plan and apply flags:
  -mode standard|degoogle  standard (default) removes ads, telemetry and the Google
                           assistant and leaves Play Services and the Play Store alone.
                           degoogle also turns those off, then checks that Netflix and
                           other protected apps still open.
  -also PKG,PKG          optional packages to turn off as well (listed by tvf plan)
  -thorough              also turn off every optional package: demo modes, manuals
                         and other preinstalled apps that only take up room
  -no-updates            also turn off the maker's own firmware updater, where the
                         catalog knows it. Security fixes stop too, and the TV may
                         still update another way
  -keep PKG,PKG          packages to leave alone
  -protect PKG,PKG       more apps that must keep opening
  -trial DURATION        how long the TV waits for tvf confirm before it reverts
                         everything by itself (default 10m, 0 turns the trial off)
  -yes                   do not ask before applying


Audit flags:
  -json FILE             also write the full report as JSON
  -raw DIR               save raw command output (for bug reports; contains device IDs)
  -replay DIR            rebuild a report from a -raw directory, no TV needed
`

func main() {
	if len(os.Args) < 2 {
		fmt.Fprint(os.Stderr, usage)
		os.Exit(2)
	}
	var err error
	switch os.Args[1] {
	case "devices":
		err = cmdDevices()
	case "audit":
		err = cmdAudit(os.Args[2:])
	case "plan", "apply":
		err = cmdDebloat(os.Args[1], os.Args[2:])
	case "confirm", "undo", "status":
		err = cmdJournal(os.Args[1], os.Args[2:])
	case "setup", "vpn":
		err = cmdSetup(os.Args[1], os.Args[2:])
	case "lockdown":
		err = cmdLockdown(os.Args[2:])
	case "version", "-v", "--version":
		fmt.Println("tvf", version)
	case "help", "-h", "--help":
		fmt.Print(usage)
	default:
		fmt.Fprintf(os.Stderr, "unknown command %q\n\n%s", os.Args[1], usage)
		os.Exit(2)
	}
	if err != nil {
		fmt.Fprintln(os.Stderr, "tvf:", err)
		os.Exit(1)
	}
}

func cmdDevices() error {
	bin, err := adb.Find()
	if err != nil {
		return err
	}
	devs, err := adb.Devices(bin)
	if err != nil {
		return err
	}
	if len(devs) == 0 {
		fmt.Println("No devices. Turn on network debugging on the TV, then: tvf audit -connect <tv-ip>")
		return nil
	}
	for _, d := range devs {
		fmt.Printf("%-24s %-14s %s\n", d.Serial, d.State, d.Model)
	}
	return nil
}

func cmdAudit(args []string) error {
	fs := flag.NewFlagSet("audit", flag.ExitOnError)
	connect := fs.String("connect", "", "")
	serial := fs.String("s", "", "")
	jsonOut := fs.String("json", "", "")
	rawDir := fs.String("raw", "", "")
	replay := fs.String("replay", "", "")
	fs.Usage = func() { fmt.Fprint(os.Stderr, usage) }
	_ = fs.Parse(args)

	if *replay != "" {
		rep, err := audit.Run(audit.Replay{Dir: *replay}, audit.Options{})
		if err != nil {
			return err
		}
		return emit(rep, *jsonOut)
	}

	client, err := device(*connect, *serial)
	if err != nil {
		return err
	}
	fmt.Fprintf(os.Stderr, "Reading %s (read-only, nothing is changed)...\n", client.Serial)
	rep, err := audit.Run(client, audit.Options{RawDir: *rawDir})
	if err != nil {
		return err
	}
	return emit(rep, *jsonOut)
}

// device connects if asked and returns a client for the chosen TV.
func device(connect, serial string) (*adb.Client, error) {
	bin, err := adb.Find()
	if err != nil {
		return nil, err
	}
	if connect != "" {
		if err := adb.Connect(bin, connect); err != nil {
			return nil, err
		}
		if serial == "" {
			serial = connect
			if !strings.Contains(serial, ":") {
				serial += ":5555"
			}
		}
	}
	dev, err := pickDevice(bin, serial)
	if err != nil {
		return nil, err
	}
	return &adb.Client{Bin: bin, Serial: dev}, nil
}

func newEngine(client *adb.Client) (*debloat.Engine, error) {
	// The journal belongs to the TV, not to the address it happened to have:
	// an address changes, and another TV can be handed the old one.
	id := client.Serial
	if out, err := client.Shell("getprop ro.serialno"); err == nil {
		if v := strings.TrimSpace(out); v != "" && v != "unknown" && len(v) <= 64 {
			id = v
		}
	}
	path, err := debloat.JournalPath(id)
	if err != nil {
		return nil, err
	}
	if id != client.Serial {
		// Journals written before this were named after the address.
		if old, err := debloat.JournalPath(client.Serial); err == nil {
			if _, err := os.Stat(path); errors.Is(err, os.ErrNotExist) {
				_ = os.Rename(old, path)
			}
		}
	}
	j, err := debloat.LoadJournal(path, id)
	if err != nil {
		return nil, err
	}
	return &debloat.Engine{Sh: client, Journal: j, Out: os.Stdout}, nil
}

func cmdDebloat(verb string, args []string) error {
	fs := flag.NewFlagSet(verb, flag.ExitOnError)
	connect := fs.String("connect", "", "")
	serial := fs.String("s", "", "")
	mode := fs.String("mode", "standard", "")
	also := fs.String("also", "", "")
	thorough := fs.Bool("thorough", false, "")
	noUpdates := fs.Bool("no-updates", false, "")
	keep := fs.String("keep", "", "")
	protect := fs.String("protect", "", "")
	trial := fs.Duration("trial", 10*time.Minute, "")
	yes := fs.Bool("yes", false, "")
	fs.Usage = func() { fmt.Fprint(os.Stderr, usage) }
	_ = fs.Parse(args)

	if *trial != 0 && (*trial < 20*time.Second || *trial > 24*time.Hour) {
		return errors.New("-trial must be between 20s and 24h, or 0 to turn it off")
	}
	if *trial == 0 && debloat.Mode(*mode) == debloat.Degoogle {
		return errors.New("de-Google mode always runs as a trial: Play Services can break paid apps in ways only you can see")
	}
	client, err := device(*connect, *serial)
	if err != nil {
		return err
	}
	st, err := debloat.ReadState(client)
	if err != nil {
		return err
	}
	plan, err := debloat.Build(st, debloat.Options{
		Mode:      debloat.Mode(*mode),
		Also:      split(*also),
		Thorough:  *thorough,
		NoUpdates: *noUpdates,
		Keep:      split(*keep),
		Protect:   split(*protect),
	})
	if err != nil {
		return err
	}
	plan.Text(os.Stdout)
	if verb == "plan" || len(plan.Steps) == 0 {
		if verb == "plan" && len(plan.Steps) > 0 {
			fmt.Println("\nNothing was changed. Run `tvf apply` with the same flags to do it.")
		}
		return nil
	}

	if !*yes {
		fmt.Print("\nTurn these off? Every one can be turned back on with `tvf undo`. [y/N] ")
		var answer string
		_, _ = fmt.Scanln(&answer)
		if a := strings.ToLower(strings.TrimSpace(answer)); a != "y" && a != "yes" {
			fmt.Println("Nothing was changed.")
			return nil
		}
	}
	eng, err := newEngine(client)
	if err != nil {
		return err
	}
	fmt.Println()
	res, err := eng.Apply(plan, *trial)
	if err != nil {
		return err
	}
	switch {
	case res.RolledBack:
		return fmt.Errorf("%s, so every change from this run was reverted. The TV is as it was", res.Why)
	case len(res.Disabled) == 0:
		fmt.Println("\nThe TV refused every change. Nothing is different.")
	case res.Trial != nil:
		fmt.Printf("\n%d package(s) are off, on trial for %s.\n", len(res.Disabled), *trial)
		fmt.Println("Use the TV now: press Home, open your apps, play something in Netflix.")
		fmt.Println("  Happy:      tvf confirm")
		fmt.Println("  Not happy:  tvf undo")
		fmt.Println("If you do neither, the TV turns everything back on by itself when the trial ends.")
		fmt.Println("If the TV restarts before that, run `tvf status`: it finishes putting everything back.")
	default:
		fmt.Printf("\n%d package(s) are off. `tvf undo` turns them back on.\n", len(res.Disabled))
	}
	return nil
}

func cmdSetup(verb string, args []string) error {
	fs := flag.NewFlagSet(verb, flag.ExitOnError)
	connect := fs.String("connect", "", "")
	serial := fs.String("s", "", "")
	fs.Usage = func() { fmt.Fprint(os.Stderr, usage) }
	// Flags may come before or after the package name.
	var rest []string
	for len(args) > 0 {
		_ = fs.Parse(args)
		args = fs.Args()
		if len(args) > 0 {
			rest = append(rest, args[0])
			args = args[1:]
		}
	}
	if verb == "vpn" && len(rest) != 1 {
		return fmt.Errorf("say which VPN app, or off: tvf vpn com.wireguard.android")
	}
	client, err := device(*connect, *serial)
	if err != nil {
		return err
	}
	if verb == "vpn" {
		if err := setup.AlwaysOnVPN(client, rest[0]); err != nil {
			return err
		}
		if rest[0] == "off" {
			fmt.Println("No VPN starts with the TV any more.")
		} else {
			fmt.Printf("%s will start with the TV and reconnect by itself, from the next restart.\n", rest[0])
			fmt.Println("Android runs one VPN at a time, so this replaces tv-freedom's cut-off while it is on.")
		}
		return nil
	}
	fmt.Println("Setting up tv-freedom on the TV:")
	results, err := setup.Run(client, os.Stdout)
	if err != nil {
		return err
	}
	for _, r := range results {
		if !r.OK {
			return fmt.Errorf("some steps did not work on this TV. The rest are in place")
		}
	}
	fmt.Println("Done.")
	return nil
}

func cmdJournal(verb string, args []string) error {
	fs := flag.NewFlagSet(verb, flag.ExitOnError)
	connect := fs.String("connect", "", "")
	serial := fs.String("s", "", "")
	fs.Usage = func() { fmt.Fprint(os.Stderr, usage) }
	_ = fs.Parse(args)
	client, err := device(*connect, *serial)
	if err != nil {
		return err
	}
	eng, err := newEngine(client)
	if err != nil {
		return err
	}
	switch verb {
	case "status":
		return eng.Status(os.Stdout)
	case "confirm":
		if err := eng.Confirm(); err != nil {
			return err
		}
		fmt.Println("Kept. The timer is canceled. `tvf undo` still reverts everything whenever you want.")
		return nil
	default: // undo
		for _, p := range fs.Args() {
			if !debloat.ValidPackage(p) {
				return fmt.Errorf("%q is not a package name", p)
			}
		}
		restored, err := eng.Undo(fs.Args())
		if err != nil {
			return err
		}
		if len(restored) == 0 {
			fmt.Println("Nothing to turn back on.")
		} else {
			fmt.Printf("\n%d package(s) are back on.\n", len(restored))
		}
		return nil
	}
}

func cmdLockdown(args []string) error {
	fs := flag.NewFlagSet("lockdown", flag.ExitOnError)
	connect := fs.String("connect", "", "")
	serial := fs.String("s", "", "")
	fs.Usage = func() { fmt.Fprint(os.Stderr, usage) }
	// Flags may come before or after the word undo and the items.
	var rest []string
	for len(args) > 0 {
		_ = fs.Parse(args)
		args = fs.Args()
		if len(args) > 0 {
			rest = append(rest, args[0])
			args = args[1:]
		}
	}
	if len(rest) > 0 && rest[0] != "undo" {
		return fmt.Errorf("unknown word %q: use tvf lockdown, or tvf lockdown undo", rest[0])
	}
	client, err := device(*connect, *serial)
	if err != nil {
		return err
	}
	if len(rest) == 0 {
		list, err := lockdown.Load(client)
		if err != nil {
			return err
		}
		if len(list) == 0 {
			fmt.Println("The page has changed nothing that is still in place.")
		}
		for _, c := range list {
			fmt.Printf("  %-28s %s: %s (was %s)\n", c.Item, c.Name, c.After, c.Before)
		}
		fmt.Println("Packages it turned off are not in this list: tvf status, or Clean up this TV.")
		return nil
	}
	done, err := lockdown.Undo(client, rest[1:]...)
	for _, c := range done {
		fmt.Printf("  back  %s\n", c.Item)
	}
	if err != nil {
		return err
	}
	if len(done) == 0 {
		fmt.Println("Nothing to put back.")
	}
	return nil
}

func split(s string) []string {
	var out []string
	for _, p := range strings.Split(s, ",") {
		if p = strings.TrimSpace(p); p != "" {
			out = append(out, p)
		}
	}
	return out
}

func emit(rep *audit.Report, jsonOut string) error {
	rep.Text(os.Stdout)
	if jsonOut != "" {
		b, _ := json.MarshalIndent(rep, "", "  ")
		if err := os.WriteFile(jsonOut, b, 0o600); err != nil {
			return err
		}
		fmt.Fprintf(os.Stderr, "Full report: %s\n", jsonOut)
	}
	return nil
}

func pickDevice(bin, serial string) (string, error) {
	devs, err := adb.Devices(bin)
	if err != nil {
		return "", err
	}
	var ready []adb.Device
	for _, d := range devs {
		if serial != "" && d.Serial != serial {
			continue
		}
		switch d.State {
		case "device":
			ready = append(ready, d)
		case "unauthorized":
			return "", fmt.Errorf("%s is waiting for you to accept the debugging prompt on the TV", d.Serial)
		}
	}
	switch {
	case len(ready) == 1:
		return ready[0].Serial, nil
	case len(ready) == 0 && serial != "":
		return "", fmt.Errorf("device %s not connected", serial)
	case len(ready) == 0:
		return "", errors.New("no TV connected: enable network debugging on the TV, then run tvf audit -connect <tv-ip>")
	default:
		var s []string
		for _, d := range ready {
			s = append(s, d.Serial)
		}
		return "", fmt.Errorf("several devices connected, pick one with -s: %s", strings.Join(s, ", "))
	}
}
