package debloat

import (
	"errors"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"testing"
	"time"

	"github.com/christosmouz/tv-freedom/installer/internal/known"
)

// fakeTV behaves like the shell of a TV for the commands debloat uses.
type fakeTV struct {
	installed map[string]bool
	disabled  map[string]bool
	homes     []string // packages with a home screen, best first
	ime       string
	imeErr    bool // the keyboard setting cannot be read
	assistant string
	files     map[string]string

	refuse  map[string]bool   // packages the TV will not disable
	breaks  map[string]string // disabling key stops app value from opening
	offline bool
	// dieAfter makes the TV unreachable after that many disables.
	dieAfter int
	disables int

	timerID   string
	timerPkgs []string
	timerPID  string
	focus     string
	log       []string
}

func newTV() *fakeTV {
	tv := &fakeTV{
		installed: map[string]bool{},
		disabled:  map[string]bool{},
		files:     map[string]string{},
		refuse:    map[string]bool{},
		breaks:    map[string]string{},
		homes:     []string{"com.google.android.apps.tv.launcherx", "org.tvfreedom.core"},
		ime:       "com.google.android.inputmethod.latin/.LatinIME",
		assistant: "org.tvfreedom.core/.voice.AssistActivity",
		dieAfter:  -1,
	}
	for _, p := range []string{
		"android", "com.android.systemui", "com.android.tv.settings",
		"com.google.android.apps.tv.launcherx", "com.google.android.tvrecommendations",
		"com.google.android.katniss", "com.google.android.feedback",
		"com.google.android.youtube.tv", "com.google.android.apps.mediashell",
		"com.google.android.gms", "com.google.android.gsf", "com.android.vending",
		"com.google.android.tv.remote.service", "com.google.android.webview",
		"com.google.android.inputmethod.latin", "org.tvfreedom.core",
		"io.gh.reisxd.tizentube.cobalt", "com.netflix.ninja", "com.vendor.mystery.acr",
	} {
		tv.installed[p] = true
	}
	return tv
}

func (tv *fakeTV) list(m map[string]bool) string {
	var names []string
	for p := range m {
		names = append(names, "package:"+p)
	}
	sort.Strings(names)
	return strings.Join(names, "\n") + "\n"
}

func (tv *fakeTV) home() string {
	for _, h := range tv.homes {
		if tv.installed[h] && !tv.disabled[h] {
			return h
		}
	}
	return "com.android.tv.settings"
}

// fire runs the rollback timer as the TV would when it reaches zero.
func (tv *fakeTV) fire() {
	if tv.timerID == "" || strings.TrimSpace(tv.files[trialFile]) != tv.timerID {
		tv.timerID = ""
		return
	}
	for _, p := range tv.timerPkgs {
		delete(tv.disabled, p)
	}
	delete(tv.files, trialFile)
	tv.timerID = ""
}

// reboot loses the timer but keeps files and package state.
func (tv *fakeTV) reboot() { tv.timerID, tv.timerPID = "", "" }

func (tv *fakeTV) Shell(cmd string) (string, error) {
	tv.log = append(tv.log, cmd)
	if tv.offline {
		return "", errors.New("device offline")
	}
	switch {
	case cmd == cmdPackages:
		return tv.list(tv.installed), nil
	case cmd == cmdDisabled:
		return tv.list(tv.disabled), nil
	case cmd == cmdHomes:
		var b strings.Builder
		b.WriteString("N activities found:\n")
		for _, h := range tv.homes {
			if tv.installed[h] && !tv.disabled[h] {
				b.WriteString("  Activity #0:\n    priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n    " + h + "/.Home\n")
			}
		}
		b.WriteString("    priority=-1000 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n    com.android.tv.settings/.system.FallbackHome\n")
		return b.String(), nil
	case cmd == cmdHome:
		return "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n" + tv.home() + "/.Home\n", nil
	case cmd == cmdIME:
		if tv.imeErr {
			return "", errors.New("exit status 255")
		}
		return tv.ime + "\n", nil
	case cmd == cmdAssist:
		return tv.assistant + "\n", nil
	case strings.HasPrefix(cmd, "pm disable-user --user 0 "):
		p := strings.TrimPrefix(cmd, "pm disable-user --user 0 ")
		if tv.dieAfter >= 0 && tv.disables >= tv.dieAfter {
			tv.offline = true
			return "", errors.New("device offline")
		}
		tv.disables++
		if tv.refuse[p] {
			return "Error: java.lang.SecurityException: Cannot disable a protected package: " + p, errors.New("exit status 255")
		}
		tv.disabled[p] = true
		return "Package " + p + " new state: disabled-user\n", nil
	case strings.HasPrefix(cmd, "pm enable "):
		p := strings.TrimPrefix(cmd, "pm enable ")
		delete(tv.disabled, p)
		return "Package " + p + " new state: enabled\n", nil
	case strings.HasPrefix(cmd, "echo ") && strings.Contains(cmd, " >> "):
		parts := strings.SplitN(strings.TrimPrefix(cmd, "echo "), " >> ", 2)
		tv.files[parts[1]] += parts[0] + "\n"
		return "", nil
	case strings.HasPrefix(cmd, "echo '") && strings.Contains(cmd, "| tr "):
		body := strings.TrimPrefix(cmd, "echo '")
		body = body[:strings.Index(body, "'")]
		tv.files[listFile] = strings.ReplaceAll(body, " ", "\n") + "\n"
		return "", nil
	case strings.HasPrefix(cmd, "echo ") && strings.Contains(cmd, " > "):
		parts := strings.SplitN(strings.TrimPrefix(cmd, "echo "), " > ", 2)
		tv.files[parts[1]] = parts[0] + "\n"
		return "", nil
	case strings.HasPrefix(cmd, "cat "):
		return tv.files[strings.Fields(cmd)[1]], nil
	case strings.HasPrefix(cmd, "rm -f "):
		delete(tv.files, strings.TrimPrefix(cmd, "rm -f "))
		return "", nil
	case strings.HasPrefix(cmd, "nohup sh -c '"):
		// Pull the id and the package list out of the script, as the TV's
		// shell would run it.
		id := between(cmd, `= "`, `"`)
		tv.timerID = id
		tv.timerPkgs = strings.Fields(between(cmd, "for p in ", ";"))
		tv.timerPID = "4242"
		return "4242\n", nil
	case strings.HasPrefix(cmd, "if grep -lq "):
		if tv.timerID != "" && strings.Fields(cmd)[3] == tv.timerID {
			return "alive\n", nil
		}
		return "dead\n", nil
	case strings.HasPrefix(cmd, "if grep -q "):
		f := strings.Fields(cmd)
		if tv.timerID != "" && f[3] == tv.timerID && strings.Contains(cmd, "/proc/"+tv.timerPID+"/") {
			return "alive\n", nil
		}
		return "dead\n", nil
	case strings.HasPrefix(cmd, "kill "):
		if strings.Fields(cmd)[1] == tv.timerPID {
			tv.timerID, tv.timerPID = "", ""
		}
		return "", nil
	case strings.HasPrefix(cmd, "monkey -p "):
		p := strings.Fields(cmd)[2]
		tv.focus = ""
		broken := false
		for dep, app := range tv.breaks {
			broken = broken || (app == p && tv.disabled[dep])
		}
		if tv.installed[p] && !tv.disabled[p] && !broken {
			tv.focus = p
		}
		return "", nil
	case strings.HasPrefix(cmd, "pidof "):
		if p := strings.Fields(cmd)[1]; tv.focus == p {
			return "1234\n", nil
		}
		return "", nil
	case strings.HasPrefix(cmd, "dumpsys window"):
		return "  mCurrentFocus=Window{abc u0 " + tv.focus + "/.Main}\n", nil
	case strings.HasPrefix(cmd, "input keyevent"):
		tv.focus = tv.home()
		return "", nil
	}
	return "", errors.New("fakeTV: unexpected command: " + cmd)
}

func between(s, a, b string) string {
	i := strings.Index(s, a)
	if i < 0 {
		return ""
	}
	s = s[i+len(a):]
	if j := strings.Index(s, b); j >= 0 {
		return s[:j]
	}
	return s
}

func engine(t *testing.T, tv *fakeTV) *Engine {
	t.Helper()
	j, err := LoadJournal(filepath.Join(t.TempDir(), "journal.json"), "test")
	if err != nil {
		t.Fatal(err)
	}
	return &Engine{Sh: tv, Journal: j, Out: io.Discard, Sleep: func(time.Duration) {}, NewID: func() string { return "id1" }}
}

func plan(t *testing.T, tv *fakeTV, opt Options) *Plan {
	t.Helper()
	st, err := ReadState(tv)
	if err != nil {
		t.Fatal(err)
	}
	p, err := Build(st, opt)
	if err != nil {
		t.Fatal(err)
	}
	return p
}

func pkgs(p *Plan) []string {
	var out []string
	for _, s := range p.Steps {
		out = append(out, s.Package)
	}
	sort.Strings(out)
	return out
}

func has(list []string, s string) bool {
	for _, x := range list {
		if x == s {
			return true
		}
	}
	return false
}

func TestCatalogNeverListsCriticalPackages(t *testing.T) {
	for _, e := range known.Entries() {
		if e.Level != known.LevelNone && IsCritical(e.Package) {
			t.Errorf("%s is critical but has removal level %q", e.Package, e.Level)
		}
		if !ValidPackage(e.Package) {
			t.Errorf("bad package name in catalog: %q", e.Package)
		}
	}
}

func TestStandardLeavesGoogleServicesAndUnknownPackagesAlone(t *testing.T) {
	tv := newTV()
	p := plan(t, tv, Options{Mode: Standard})
	got := pkgs(p)
	for _, must := range []string{"com.google.android.apps.tv.launcherx", "com.google.android.katniss", "com.google.android.feedback", "com.google.android.youtube.tv", "com.google.android.tvrecommendations"} {
		if !has(got, must) {
			t.Errorf("standard plan is missing %s: %v", must, got)
		}
	}
	for _, never := range []string{"com.google.android.gms", "com.google.android.gsf", "com.android.vending", "com.vendor.mystery.acr", "com.netflix.ninja", "com.google.android.apps.mediashell", "com.google.android.webview", "com.google.android.tv.remote.service", "com.google.android.inputmethod.latin"} {
		if has(got, never) {
			t.Errorf("standard plan must not touch %s", never)
		}
	}
	if len(p.Protected) != 1 || p.Protected[0].Package != "com.netflix.ninja" {
		t.Errorf("Netflix should be listed as protected, got %v", p.Protected)
	}
}

func TestStandInsAreRequired(t *testing.T) {
	tv := newTV()
	delete(tv.installed, "org.tvfreedom.core")            // no other home screen, no assistant
	delete(tv.installed, "io.gh.reisxd.tizentube.cobalt") // no other YouTube
	p := plan(t, tv, Options{Mode: Standard})
	got := pkgs(p)
	for _, kept := range []string{"com.google.android.apps.tv.launcherx", "com.google.android.katniss", "com.google.android.youtube.tv"} {
		if has(got, kept) {
			t.Errorf("%s must stay when nothing can stand in for it", kept)
		}
	}
	if len(p.Skipped) != 3 {
		t.Errorf("want 3 skipped with reasons, got %v", p.Skipped)
	}
}

func TestAlsoAndKeep(t *testing.T) {
	tv := newTV()
	p := plan(t, tv, Options{Mode: Standard, Also: []string{"com.google.android.apps.mediashell"}, Keep: []string{"com.google.android.feedback"}})
	got := pkgs(p)
	if !has(got, "com.google.android.apps.mediashell") || has(got, "com.google.android.feedback") {
		t.Errorf("also/keep not honoured: %v", got)
	}
	st, _ := ReadState(tv)
	if _, err := Build(st, Options{Also: []string{"com.vendor.mystery.acr"}}); err == nil {
		t.Error("an unknown package must be refused")
	}
	if _, err := Build(st, Options{Also: []string{"com.google.android.gms"}}); err == nil {
		t.Error("Play Services must be refused outside de-Google mode")
	}
	if _, err := Build(st, Options{Also: []string{"com.google.android.webview"}}); err == nil {
		t.Error("a keep-listed package must be refused")
	}
}

func TestApplyConfirmUndo(t *testing.T) {
	tv := newTV()
	e := engine(t, tv)
	p := plan(t, tv, Options{Mode: Standard})
	res, err := e.Apply(p, 10*time.Minute)
	if err != nil || res.RolledBack {
		t.Fatalf("apply: %v %+v", err, res)
	}
	if len(res.Disabled) != len(p.Steps) || res.Trial == nil {
		t.Fatalf("want all %d off and a trial, got %+v", len(p.Steps), res)
	}
	if tv.home() != "org.tvfreedom.core" {
		t.Fatalf("home is %s", tv.home())
	}
	if _, err := e.Apply(p, time.Minute); !errors.Is(err, ErrTrialRunning) {
		t.Fatalf("a second apply during a trial must be refused, got %v", err)
	}
	if err := e.Confirm(); err != nil {
		t.Fatal(err)
	}
	tv.fire() // a late timer must do nothing after confirm
	if !tv.disabled["com.google.android.katniss"] {
		t.Fatal("confirmed changes were reverted")
	}
	// The owner turned one thing off by hand before; undo must not touch it.
	tv.disabled["com.vendor.mystery.acr"] = true
	restored, err := e.Undo(nil)
	if err != nil {
		t.Fatal(err)
	}
	if len(restored) != len(p.Steps) {
		t.Fatalf("restored %d, want %d", len(restored), len(p.Steps))
	}
	if len(tv.disabled) != 1 || !tv.disabled["com.vendor.mystery.acr"] {
		t.Fatalf("after undo only the owner's own change should remain: %v", tv.disabled)
	}
	if _, ok := tv.files[listFile]; ok {
		t.Error("the list on the TV should be gone after a full undo")
	}
}

func TestTimerRevertsUnconfirmedTrial(t *testing.T) {
	tv := newTV()
	e := engine(t, tv)
	if _, err := e.Apply(plan(t, tv, Options{Mode: Standard}), time.Minute); err != nil {
		t.Fatal(err)
	}
	tv.fire()
	if len(tv.disabled) != 0 {
		t.Fatalf("timer left packages off: %v", tv.disabled)
	}
	if err := e.Confirm(); err == nil {
		t.Error("confirm after the timer fired must say so")
	}
	if e.Journal.Trial != nil || len(e.Journal.Off()) != 0 {
		t.Errorf("journal not reconciled: %+v", e.Journal)
	}
}

func TestRestartDuringTrialStillRollsBack(t *testing.T) {
	tv := newTV()
	e := engine(t, tv)
	if _, err := e.Apply(plan(t, tv, Options{Mode: Standard}), time.Minute); err != nil {
		t.Fatal(err)
	}
	tv.reboot()
	if err := e.Reconcile(); err != nil {
		t.Fatal(err)
	}
	if len(tv.disabled) != 0 || e.Journal.Trial != nil {
		t.Fatalf("a lost timer must end in a rollback: %v", tv.disabled)
	}
}

func TestRefusedPackageIsReportedNotFatal(t *testing.T) {
	tv := newTV()
	tv.refuse["com.google.android.feedback"] = true
	e := engine(t, tv)
	res, err := e.Apply(plan(t, tv, Options{Mode: Standard}), 0)
	if err != nil || res.RolledBack {
		t.Fatalf("apply: %v %+v", err, res)
	}
	if len(res.Failed) != 1 || res.Failed[0].Package != "com.google.android.feedback" {
		t.Fatalf("want one refusal, got %+v", res.Failed)
	}
	if has(e.Journal.Off(), "com.google.android.feedback") {
		t.Error("a refused package must not be recorded as off")
	}
}

func TestLosingTheLastHomeScreenRollsBack(t *testing.T) {
	tv := newTV()
	e := engine(t, tv)
	p := plan(t, tv, Options{Mode: Standard})
	// The replacement home screen disappears between planning and applying.
	delete(tv.installed, "org.tvfreedom.core")
	res, err := e.Apply(p, 0)
	if err != nil {
		t.Fatal(err)
	}
	if !res.RolledBack || len(tv.disabled) != 0 {
		t.Fatalf("want rollback with nothing left off, got %+v, disabled %v", res, tv.disabled)
	}
	if tv.home() != "com.google.android.apps.tv.launcherx" {
		t.Fatalf("home is %s", tv.home())
	}
}

func TestDegoogleRollsBackWhenNetflixStopsOpening(t *testing.T) {
	tv := newTV()
	tv.breaks["com.google.android.gms"] = "com.netflix.ninja"
	e := engine(t, tv)
	p := plan(t, tv, Options{Mode: Degoogle})
	if !has(pkgs(p), "com.google.android.gms") || has(pkgs(p), "com.netflix.ninja") {
		t.Fatalf("bad de-Google plan: %v", pkgs(p))
	}
	res, err := e.Apply(p, 10*time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	if !res.RolledBack || !strings.Contains(res.Why, "Netflix") {
		t.Fatalf("want rollback naming Netflix, got %+v", res)
	}
	if len(tv.disabled) != 0 {
		t.Fatalf("rollback left packages off: %v", tv.disabled)
	}
	if e.Journal.Trial != nil || tv.files[trialFile] != "" {
		t.Error("the timer should be cancelled after a complete rollback")
	}
}

func TestDegoogleKeepsChangesWhenNetflixStillOpens(t *testing.T) {
	tv := newTV()
	e := engine(t, tv)
	res, err := e.Apply(plan(t, tv, Options{Mode: Degoogle}), 10*time.Minute)
	if err != nil || res.RolledBack {
		t.Fatalf("apply: %v %+v", err, res)
	}
	if !tv.disabled["com.google.android.gms"] || res.Trial == nil {
		t.Fatal("Play Services should be off and on trial")
	}
}

func TestLostContactLeavesTheTimerArmed(t *testing.T) {
	tv := newTV()
	tv.dieAfter = 2
	e := engine(t, tv)
	_, err := e.Apply(plan(t, tv, Options{Mode: Standard}), time.Minute)
	if err == nil {
		t.Fatal("want an error when the TV goes away")
	}
	if strings.TrimSpace(tv.files[trialFile]) != "id1" {
		t.Fatal("the timer must stay armed when rollback could not finish")
	}
	tv.offline = false
	tv.fire()
	if len(tv.disabled) != 0 {
		t.Fatalf("timer did not finish the rollback: %v", tv.disabled)
	}
}

func TestNoTimerNoChange(t *testing.T) {
	tv := newTV()
	e := engine(t, tv)
	e.NewID = func() string { return "id1" }
	p := plan(t, tv, Options{Mode: Standard})
	// A TV whose shell cannot keep a background job: the timer check fails.
	broken := &noTimer{fakeTV: tv}
	e.Sh = broken
	if _, err := e.Apply(p, time.Minute); err == nil {
		t.Fatal("apply must refuse when the timer cannot be started")
	}
	if len(tv.disabled) != 0 {
		t.Fatalf("nothing may change without a timer: %v", tv.disabled)
	}
}

type noTimer struct{ *fakeTV }

func (n *noTimer) Shell(cmd string) (string, error) {
	if strings.HasPrefix(cmd, "if grep -q ") {
		return "dead\n", nil
	}
	return n.fakeTV.Shell(cmd)
}

// A second run in which the TV refuses everything must leave an earlier,
// confirmed run exactly as it was.
func TestRefusingEverythingLeavesEarlierRunsOff(t *testing.T) {
	tv := newTV()
	e := engine(t, tv)
	first := plan(t, tv, Options{Mode: Standard})
	if _, err := e.Apply(first, time.Minute); err != nil {
		t.Fatal(err)
	}
	if err := e.Confirm(); err != nil {
		t.Fatal(err)
	}
	before := len(tv.disabled)

	const late = "com.google.android.apps.tv.dreamx" // shows up later, and the TV will not let go of it
	tv.installed[late] = true
	tv.refuse[late] = true
	second := plan(t, tv, Options{Mode: Standard})
	if got := pkgs(second); len(got) != 1 || got[0] != late {
		t.Fatalf("second plan should hold only %s, got %v", late, got)
	}
	res, err := e.Apply(second, time.Minute)
	if err != nil || res.RolledBack {
		t.Fatalf("apply: %v %+v", err, res)
	}
	if len(res.Disabled) != 0 || res.Trial != nil || e.Journal.Trial != nil {
		t.Fatalf("nothing was turned off, so no trial may be left: %+v", res)
	}
	if tv.timerID != "" || tv.files[trialFile] != "" {
		t.Error("the timer of an empty run is still on the TV")
	}
	if len(tv.disabled) != before {
		t.Fatalf("the confirmed run was touched: %d off before, %d after", before, len(tv.disabled))
	}
	for _, p := range pkgs(first) {
		if !strings.Contains(tv.files[listFile], p) {
			t.Errorf("%s fell off the list on the TV", p)
		}
	}
}

// A trial whose file is lost, or replaced by someone else's, did not end with
// the timer doing its work. It must still end in a rollback.
func TestLostOrReplacedTrialFileStillRollsBack(t *testing.T) {
	for name, file := range map[string]string{"lost": "", "replaced": "deadbeefdeadbeef\n"} {
		t.Run(name, func(t *testing.T) {
			tv := newTV()
			e := engine(t, tv)
			if _, err := e.Apply(plan(t, tv, Options{Mode: Standard}), time.Minute); err != nil {
				t.Fatal(err)
			}
			if file == "" {
				delete(tv.files, trialFile)
			} else {
				tv.files[trialFile] = file
			}
			if err := e.Reconcile(); err != nil {
				t.Fatal(err)
			}
			if len(tv.disabled) != 0 {
				t.Fatalf("packages left off with no trial and no confirmation: %v", tv.disabled)
			}
			if e.Journal.Trial != nil || len(e.Journal.Off()) != 0 {
				t.Errorf("journal not reconciled: %+v", e.Journal)
			}
			if tv.files[trialFile] != file {
				t.Errorf("someone else's trial file was changed: %q", tv.files[trialFile])
			}
		})
	}
}

// A trial started elsewhere is left alone while its timer runs.
func TestApplyWaitsForATrialStartedElsewhere(t *testing.T) {
	tv := newTV()
	tv.files[trialFile] = "deadbeefdeadbeef\n"
	tv.timerID, tv.timerPID = "deadbeefdeadbeef", "77"
	e := engine(t, tv)
	if _, err := e.Apply(plan(t, tv, Options{Mode: Standard}), time.Minute); !errors.Is(err, ErrForeignTrial) {
		t.Fatalf("want ErrForeignTrial, got %v", err)
	}
	if len(tv.disabled) != 0 || tv.timerID != "deadbeefdeadbeef" {
		t.Fatal("the other trial was disturbed")
	}
	// Once that timer is gone the file is only a leftover, and tvf may go on.
	tv.timerID, tv.timerPID = "", ""
	if res, err := e.Apply(plan(t, tv, Options{Mode: Standard}), time.Minute); err != nil || res.Trial == nil {
		t.Fatalf("apply after the other trial ended: %v %+v", err, res)
	}
}

// Without knowing which keyboard is in use, no plan is made at all.
func TestUnreadableKeyboardStopsThePlan(t *testing.T) {
	tv := newTV()
	tv.imeErr = true
	if _, err := ReadState(tv); err == nil {
		t.Error("a keyboard setting that cannot be read must stop the plan")
	}
	tv.imeErr, tv.ime = false, "Error: no such setting"
	if _, err := ReadState(tv); err == nil {
		t.Error("an answer that is not a component must stop the plan")
	}
	for _, none := range []string{"null", ""} {
		tv.ime = none
		if st, err := ReadState(tv); err != nil || st.IME != "" {
			t.Errorf("%q means no keyboard is set: %v %+v", none, err, st)
		}
	}
}

// The timer is a shell script the TV runs by itself, so run the real text
// under sh with a stand-in for pm.
func TestTimerScriptRunsUnderARealShell(t *testing.T) {
	if _, err := exec.LookPath("sh"); err != nil {
		t.Skip("no sh on this computer")
	}
	run := func(t *testing.T, inFile string) (calls string, fileLeft bool) {
		dir := t.TempDir()
		file := filepath.Join(dir, "trial")
		log := filepath.Join(dir, "pm.log")
		if inFile != "" {
			if err := os.WriteFile(file, []byte(inFile+"\n"), 0o600); err != nil {
				t.Fatal(err)
			}
		}
		pm := "#!/bin/sh\necho \"$@\" >> " + log + "\n"
		if err := os.WriteFile(filepath.Join(dir, "pm"), []byte(pm), 0o700); err != nil {
			t.Fatal(err)
		}
		cmd := exec.Command("sh", "-c", timerScript(file, "abc123", []string{"com.a.one", "com.b.two"}, 0))
		cmd.Env = append(os.Environ(), "PATH="+dir+string(os.PathListSeparator)+os.Getenv("PATH"))
		if out, err := cmd.CombinedOutput(); err != nil {
			t.Fatalf("script failed: %v\n%s", err, out)
		}
		b, _ := os.ReadFile(log)
		_, err := os.Stat(file)
		return string(b), err == nil
	}

	calls, left := run(t, "abc123")
	if calls != "enable com.a.one\nenable com.b.two\n" || left {
		t.Errorf("its own trial: pm calls %q, file left %v", calls, left)
	}
	if calls, left := run(t, "another"); calls != "" || !left {
		t.Errorf("someone else's trial: pm calls %q, file left %v", calls, left)
	}
	if calls, _ := run(t, ""); calls != "" {
		t.Errorf("confirmed (no file): pm calls %q", calls)
	}
}

func TestUndoLeavesAloneWhatItDidNotTurnOff(t *testing.T) {
	tv := newTV()
	e := engine(t, tv)
	const theirs = "com.example.owner.turned.this.off"
	tv.installed[theirs] = true
	tv.disabled[theirs] = true
	if _, err := e.Undo([]string{theirs}); err == nil {
		t.Fatal("undo switched on a package tvf never turned off")
	}
	if !tv.disabled[theirs] {
		t.Error("the owner's own choice was undone")
	}
}

func TestThoroughTakesTheOptionalPackagesToo(t *testing.T) {
	tv := newTV()
	const manual = "com.sony.dtv.imanual" // optional: harmless, and nobody asked for it
	tv.installed[manual] = true
	if has(pkgs(plan(t, tv, Options{Mode: Standard})), manual) {
		t.Fatal("an optional package was planned without being asked for")
	}
	if !has(pkgs(plan(t, tv, Options{Mode: Standard, Thorough: true})), manual) {
		t.Fatal("thorough left an optional package out")
	}
	if has(pkgs(plan(t, tv, Options{Mode: Standard, Thorough: true, Keep: []string{manual}})), manual) {
		t.Fatal("thorough took a package the owner asked to keep")
	}
}

func TestUpdaterOnlyGoesWhenAskedFor(t *testing.T) {
	tv := newTV()
	const updater = "com.tcl.versionUpdateApp"
	tv.installed[updater] = true
	for _, opt := range []Options{{Mode: Standard}, {Mode: Standard, Thorough: true}, {Mode: Degoogle}} {
		p := plan(t, tv, opt)
		if has(pkgs(p), updater) {
			t.Errorf("%+v turns updates off without being asked", opt)
		}
		for _, s := range p.Optional {
			if s.Package == updater {
				t.Errorf("%+v offers the updater as if it were clutter", opt)
			}
		}
	}
	if !has(pkgs(plan(t, tv, Options{Mode: Standard, NoUpdates: true})), updater) {
		t.Error("asked for, and left on")
	}
	st, err := ReadState(tv)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := Build(st, Options{Mode: Standard, Also: []string{updater}}); err == nil {
		t.Error("-also took the updater without the flag that explains it")
	}
}

func TestBuiltInRecogniserIsNamedNotRemoved(t *testing.T) {
	tv := newTV()
	const part = "com.tcl.ttvs"
	tv.installed[part] = true
	for _, opt := range []Options{{Mode: Standard, Thorough: true, NoUpdates: true}, {Mode: Degoogle, Thorough: true}} {
		if has(pkgs(plan(t, tv, opt)), part) {
			t.Errorf("%+v turns off a part the TV needs", opt)
		}
	}
	st, err := ReadState(tv)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := Build(st, Options{Mode: Standard, Also: []string{part}}); err == nil {
		t.Error("-also took a part the TV needs")
	}
}
