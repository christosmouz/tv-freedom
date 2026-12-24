// Package audit builds a read-only privacy report for an Android TV.
// Nothing here writes to the device.
package audit

import (
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"

	"github.com/christosmouz/tv-freedom/installer/internal/known"
)

// Shell runs a read-only shell command on the device.
type Shell interface {
	Shell(cmd string) (string, error)
}

// Report is the full audit result.
type Report struct {
	GeneratedAt time.Time  `json:"generated_at"`
	Device      DeviceInfo `json:"device"`
	Uploaders   []Uploader `json:"uploaders"`
	Window      *Window    `json:"traffic_window,omitempty"`
	TotalTx     int64      `json:"total_tx_bytes"`
	TotalRx     int64      `json:"total_rx_bytes"`
	MicHolders  []string   `json:"mic_permission_holders"`
	CamHolders  []string   `json:"camera_permission_holders"`
	OpUses      []OpUse    `json:"sensor_use"`
	Flagged     []Flagged  `json:"flagged_packages"`
	Roles       Roles      `json:"roles"`
	Exposure    []string   `json:"exposure"`
	Counts      Counts     `json:"counts"`
	Errors      []string   `json:"errors,omitempty"`
	// Unread names what the TV would not hand over. A section built on one
	// of these says so instead of reporting that it found nothing.
	Unread []string `json:"unread,omitempty"`
}

func (r *Report) unread(name string) bool {
	for _, n := range r.Unread {
		if n == name {
			return true
		}
	}
	return false
}

// DeviceInfo identifies the TV.
type DeviceInfo struct {
	Manufacturer string `json:"manufacturer"`
	Brand        string `json:"brand"`
	Model        string `json:"model"`
	Board        string `json:"board"`
	Hardware     string `json:"hardware"`
	Android      string `json:"android"`
	SDK          string `json:"sdk"`
	Fingerprint  string `json:"fingerprint"`
	BuildType    string `json:"build_type"`
	Bootloader   string `json:"bootloader_locked"`
	VerifiedBoot string `json:"verified_boot"`
}

// Window is the time span the traffic numbers cover.
type Window struct {
	From time.Time `json:"from"`
	To   time.Time `json:"to"`
}

// Uploader is one UID's traffic, attributed to packages.
type Uploader struct {
	UID      int      `json:"uid"`
	Label    string   `json:"label"`
	Packages []string `json:"packages"`
	Tx       int64    `json:"tx_bytes"`
	Rx       int64    `json:"rx_bytes"`
	Flags    []string `json:"flags,omitempty"`
}

// Flagged is a package with a classification.
type Flagged struct {
	Package  string         `json:"package"`
	Category known.Category `json:"category"`
	Note     string         `json:"note"`
	Known    bool           `json:"known"`
	System   bool           `json:"system"`
	Disabled bool           `json:"disabled"`
}

// Roles are the components that sit in privileged positions.
type Roles struct {
	Home          string   `json:"home"`
	Assistant     string   `json:"assistant"`
	VoiceService  string   `json:"voice_interaction_service"`
	Recognizer    string   `json:"voice_recognition_service"`
	Keyboard      string   `json:"keyboard"`
	Accessibility []string `json:"accessibility_services"`
}

// Counts summarizes the package inventory.
type Counts struct {
	Packages int `json:"packages"`
	System   int `json:"system"`
	Disabled int `json:"disabled"`
	Flagged  int `json:"flagged"`
}

// Options control collection.
type Options struct {
	// RawDir, if set, receives the raw output of every command (for bug
	// reports and parser fixtures). It may contain device identifiers.
	RawDir string
}

type collector struct {
	sh   Shell
	opts Options
	rep  *Report
}

func (c *collector) run(name, cmd string) string {
	out, err := c.sh.Shell(cmd)
	if err != nil {
		c.rep.Errors = append(c.rep.Errors, fmt.Sprintf("%s: %v", name, err))
		c.rep.Unread = append(c.rep.Unread, name)
	} else if strings.TrimSpace(out) == "" && (name == "package_dump" || name == "appops") {
		c.rep.Unread = append(c.rep.Unread, name)
	}
	if c.opts.RawDir != "" {
		_ = os.WriteFile(filepath.Join(c.opts.RawDir, name+".txt"), []byte(out), 0o600)
	}
	return out
}

// Run collects the report.
func Run(sh Shell, opts Options) (*Report, error) {
	rep := &Report{GeneratedAt: time.Now()}
	c := &collector{sh: sh, opts: opts, rep: rep}
	if opts.RawDir != "" {
		if err := os.MkdirAll(opts.RawDir, 0o700); err != nil {
			return nil, err
		}
	}

	props := ParseGetprop(c.run("getprop", "getprop"))
	rep.Device = DeviceInfo{
		Manufacturer: props["ro.product.manufacturer"],
		Brand:        props["ro.product.brand"],
		Model:        props["ro.product.model"],
		Board:        props["ro.product.board"],
		Hardware:     props["ro.hardware"],
		Android:      props["ro.build.version.release"],
		SDK:          props["ro.build.version.sdk"],
		Fingerprint:  props["ro.build.fingerprint"],
		BuildType:    props["ro.build.type"],
		Bootloader:   props["ro.boot.flash.locked"],
		VerifiedBoot: props["ro.boot.verifiedbootstate"],
	}

	pkgs := dedupePackages(ParsePackages(c.run("packages", "pm list packages -f -U")))
	system := ParsePackageNames(c.run("packages_system", "pm list packages -s"))
	disabled := ParsePackageNames(c.run("packages_disabled", "pm list packages -d"))
	byUID := map[int][]string{}
	for i := range pkgs {
		pkgs[i].System = system[pkgs[i].Name]
		pkgs[i].Disabled = disabled[pkgs[i].Name]
		byUID[pkgs[i].UID] = append(byUID[pkgs[i].UID], pkgs[i].Name)
	}
	rep.Counts.Packages = len(pkgs)
	rep.Counts.System = len(system)
	rep.Counts.Disabled = len(disabled)

	flagByPkg := map[string]*known.Match{}
	for _, p := range pkgs {
		m := known.Classify(p.Name)
		if m == nil {
			continue
		}
		flagByPkg[p.Name] = m
		// An updater is neither: it is only turned off by an owner who asks for that.
		if m.Category == known.Keep || m.Category == known.Updater {
			continue
		}
		rep.Flagged = append(rep.Flagged, Flagged{
			Package: p.Name, Category: m.Category, Note: m.Note, Known: m.Known,
			System: p.System, Disabled: p.Disabled,
		})
	}
	sort.Slice(rep.Flagged, func(i, j int) bool {
		a, b := rep.Flagged[i], rep.Flagged[j]
		if a.Known != b.Known {
			return a.Known
		}
		if a.Category != b.Category {
			return categoryRank(a.Category) < categoryRank(b.Category)
		}
		return a.Package < b.Package
	})
	for _, f := range rep.Flagged {
		if !f.Disabled {
			rep.Counts.Flagged++
		}
	}

	ns := ParseNetstats(c.run("netstats", "dumpsys netstats detail"))
	if !ns.From.IsZero() {
		rep.Window = &Window{From: ns.From, To: ns.To}
	}
	rep.TotalTx, rep.TotalRx = ns.DevTx, ns.DevRx
	for uid, t := range ns.ByUID {
		if t.Tx == 0 && t.Rx == 0 {
			continue
		}
		names := append([]string(nil), byUID[uid]...)
		sort.Strings(names)
		u := Uploader{UID: uid, Label: uidLabel(uid, names), Packages: names, Tx: t.Tx, Rx: t.Rx}
		for _, n := range names {
			if m := flagByPkg[n]; m != nil && m.Category != known.Keep && m.Category != known.Updater {
				u.Flags = append(u.Flags, string(m.Category))
			}
		}
		u.Flags = dedupe(u.Flags)
		rep.Uploaders = append(rep.Uploaders, u)
	}
	sort.Slice(rep.Uploaders, func(i, j int) bool { return rep.Uploaders[i].Tx > rep.Uploaders[j].Tx })

	dp := c.run("package_dump", "dumpsys package")
	rep.MicHolders = ParseGrantedPermission(dp, "android.permission.RECORD_AUDIO")
	rep.CamHolders = ParseGrantedPermission(dp, "android.permission.CAMERA")

	uses := ParseAppOps(c.run("appops", "dumpsys appops"), map[string]bool{"RECORD_AUDIO": true, "CAMERA": true})
	for _, u := range uses {
		if u.Accesses == 0 {
			continue
		}
		rep.OpUses = append(rep.OpUses, u)
	}

	setting := func(ns, key string) string {
		v := strings.TrimSpace(c.run("setting_"+key, "settings get "+ns+" "+key))
		if v == "null" {
			return ""
		}
		return v
	}
	rep.Roles = Roles{
		Home:          ParseResolvedActivity(c.run("home", "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME")),
		Assistant:     setting("secure", "assistant"),
		VoiceService:  setting("secure", "voice_interaction_service"),
		Recognizer:    setting("secure", "voice_recognition_service"),
		Keyboard:      setting("secure", "default_input_method"),
		Accessibility: SplitComponentList(setting("secure", "enabled_accessibility_services")),
	}

	if setting("global", "adb_wifi_enabled") == "1" {
		rep.Exposure = append(rep.Exposure, "Wireless debugging is on")
	}
	if port := strings.TrimSpace(props["service.adb.tcp.port"]); port != "" && port != "-1" && port != "0" {
		rep.Exposure = append(rep.Exposure, "ADB listens on TCP port "+port+": anyone on your network can try to connect")
	}
	if kb := rep.Roles.Keyboard; kb != "" && !standardKeyboards[componentPackage(kb)] {
		rep.Exposure = append(rep.Exposure, "Keyboard is "+componentPackage(kb)+": a non-standard keyboard sees everything you type, passwords included")
	}
	if len(rep.Roles.Accessibility) > 0 {
		rep.Exposure = append(rep.Exposure, fmt.Sprintf("%d accessibility service(s) enabled: these can read the screen and inject input", len(rep.Roles.Accessibility)))
	}
	return rep, nil
}

// standardKeyboards are stock keyboards from AOSP and Google.
var standardKeyboards = map[string]bool{
	"com.google.android.inputmethod.latin": true, // Gboard (phone and TV)
	"com.google.android.leanback.ime":      true, // Leanback keyboard
	"com.android.inputmethod.latin":        true, // AOSP keyboard
	"org.tvfreedom.core":                   true, // ours, while a phone types
}

func componentPackage(c string) string {
	p, _, _ := strings.Cut(c, "/")
	return p
}

func dedupePackages(in []Package) []Package {
	seen := map[string]bool{}
	out := in[:0]
	for _, p := range in {
		if !seen[p.Name] {
			seen[p.Name] = true
			out = append(out, p)
		}
	}
	return out
}

func categoryRank(c known.Category) int {
	switch c {
	case known.ACR:
		return 0
	case known.Telemetry:
		return 1
	case known.Voice:
		return 2
	case known.Ads:
		return 3
	default:
		return 4
	}
}

var sharedUIDs = map[int]string{
	0:    "root",
	1000: "Android system",
	1001: "radio",
	1002: "bluetooth",
	1010: "wifi",
	1013: "media server",
	1020: "mDNS",
	1021: "GPS",
	1041: "audio server",
	1047: "camera server",
	1051: "DNS resolver",
	1073: "network stack",
	2000: "shell (ADB)",
	-4:   "removed apps",
	-5:   "tethering",
}

func uidLabel(uid int, pkgs []string) string {
	if name, ok := sharedUIDs[uid]; ok {
		if len(pkgs) > 1 {
			return fmt.Sprintf("%s (uid %d, %d packages)", name, uid, len(pkgs))
		}
		return fmt.Sprintf("%s (uid %d)", name, uid)
	}
	switch len(pkgs) {
	case 0:
		return fmt.Sprintf("uid %d", uid)
	case 1:
		return pkgs[0]
	default:
		return fmt.Sprintf("%s +%d (uid %d)", pkgs[0], len(pkgs)-1, uid)
	}
}

func dedupe(in []string) []string {
	seen := map[string]bool{}
	var out []string
	for _, s := range in {
		if !seen[s] {
			seen[s] = true
			out = append(out, s)
		}
	}
	return out
}
