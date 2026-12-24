package debloat

import (
	"crypto/rand"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"regexp"
	"strconv"
	"strings"
	"time"

	"github.com/christosmouz/tv-freedom/installer/internal/known"
)

// Files tvf keeps on the TV. Both are plain text the shell user can read.
const (
	trialFile = "/data/local/tmp/tvf-trial"    // id of the trial in progress
	listFile  = "/data/local/tmp/tvf-disabled" // packages tvf turned off
)

// Next to trialFile, every trial has a file of its own that names its
// packages. While it is there, nobody has said keep. The trial's timer goes by
// this file alone, so a second trial cannot end the first, and the TV app
// finishes a trial whose timer a restart took away.
func openFile(id string) string { return trialFile + "-" + id }

const (
	cmdList   = "cat " + listFile + " 2>/dev/null || true"
	cmdTrials = "for f in " + trialFile + `-*; do [ -f "$f" ] && echo "$f $(cat "$f")"; done; true`
)

// Engine applies and reverts plans on one TV.
type Engine struct {
	Sh      Shell
	Journal *Journal
	Out     io.Writer

	// Hooks for tests.
	Sleep func(time.Duration)
	Now   func() time.Time
	NewID func() string
	// AppWait is how long a protected app gets to open. Zero means 12 s.
	AppWait time.Duration
}

func (e *Engine) now() time.Time {
	if e.Now != nil {
		return e.Now()
	}
	return time.Now()
}

func (e *Engine) sleep(d time.Duration) {
	if e.Sleep != nil {
		e.Sleep(d)
		return
	}
	time.Sleep(d)
}

func (e *Engine) newID() string {
	if e.NewID != nil {
		return e.NewID()
	}
	b := make([]byte, 8)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

func (e *Engine) say(format string, a ...any) {
	if e.Out != nil {
		fmt.Fprintf(e.Out, format+"\n", a...)
	}
}

// Result is what an Apply did.
type Result struct {
	Disabled   []string
	Failed     []Skip
	RolledBack bool   // something went wrong and everything from this run was undone
	Why        string // the reason for a rollback
	Trial      *Trial // set when the changes wait for confirmation

	touched []string // every package this run tried to turn off
}

// ErrForeignTrial means the TV is counting down a trial this computer did not start.
var ErrForeignTrial = errors.New("this TV is in the middle of a trial started somewhere else (another computer, or Clean up this TV on the TV itself). Let it end, or finish it there, then run this again")

// ErrTrialRunning means an earlier change still waits for confirm or undo.
var ErrTrialRunning = errors.New("an earlier change is still on trial: run `tvf confirm` to keep it or `tvf undo` to revert it")

// Apply turns off every package in the plan.
//
// With trial > 0 the TV is first given a timer that turns everything back
// on by itself. Confirm cancels the timer. Without confirmation the TV ends
// up exactly as it was, even if this computer is gone by then. A restart of
// the TV takes the timer away: then the tv-freedom app on the TV turns
// everything back on, or, without the app, the next tvf command does.
func (e *Engine) Apply(plan *Plan, trial time.Duration) (*Result, error) {
	res := &Result{}
	if len(plan.Steps) == 0 {
		return res, nil
	}
	if err := e.Reconcile(); err != nil {
		return nil, err
	}
	if e.Journal.Trial != nil {
		return nil, ErrTrialRunning
	}
	// A trial this journal does not know: another computer, or the TV's own
	// clean-up page, started it. Starting a second one would take its timer
	// away and leave its packages off with nobody asked.
	open, err := e.trials()
	if err != nil {
		return nil, err
	}
	id, err := e.trialOnDevice()
	if err != nil {
		return nil, err
	}
	if id != "" {
		open[id] = nil
	}
	for id := range open {
		if on, err := e.timerRunning(id); err != nil {
			return nil, err
		} else if on {
			return nil, ErrForeignTrial
		}
	}
	for _, s := range plan.Steps {
		if !ValidPackage(s.Package) || IsCritical(s.Package) {
			return nil, fmt.Errorf("refusing to touch %s", s.Package)
		}
	}

	if trial > 0 {
		var pkgs []string
		for _, s := range plan.Steps {
			pkgs = append(pkgs, s.Package)
		}
		t, err := e.arm(pkgs, trial)
		if err != nil {
			return nil, fmt.Errorf("could not start the safety timer, so nothing was changed: %w", err)
		}
		e.Journal.Trial = t
		res.Trial = t
		if err := e.Journal.Save(); err != nil {
			e.disarm(t)
			return nil, err
		}
	}

	for _, s := range plan.Steps {
		// Record first, on this computer and on the TV, then act.
		e.Journal.Entries = append(e.Journal.Entries, Entry{Package: s.Package, Mode: plan.Mode, At: e.now(), State: StatePending})
		ent := &e.Journal.Entries[len(e.Journal.Entries)-1]
		res.touched = append(res.touched, s.Package)
		if err := e.Journal.Save(); err != nil {
			return e.fail(res, "could not write the journal: "+err.Error())
		}
		if _, err := e.Sh.Shell("echo " + s.Package + " >> " + listFile); err != nil {
			return e.fail(res, "could not write the journal on the TV: "+err.Error())
		}

		out, err := e.Sh.Shell("pm disable-user --user 0 " + s.Package)
		off, verr := e.isDisabled(s.Package)
		switch {
		case verr != nil:
			// The TV stopped answering. Leave the entry pending: undo and
			// the timer both cover it.
			return e.fail(res, "lost contact with the TV: "+verr.Error())
		case off:
			ent.State = StateDisabled
			res.Disabled = append(res.Disabled, s.Package)
			e.say("  off   %s", s.Package)
		default:
			ent.State = StateFailed
			ent.Note = firstLine(out, err)
			res.Failed = append(res.Failed, Skip{Package: s.Package, Reason: ent.Note})
			e.say("  kept  %s (the TV refused: %s)", s.Package, ent.Note)
		}
		if err := e.Journal.Save(); err != nil {
			return e.fail(res, "could not write the journal: "+err.Error())
		}
	}

	if len(res.Disabled) == 0 {
		// The TV refused everything: there is nothing to try, so the timer
		// goes. Packages from earlier, confirmed runs are not touched.
		if res.Trial != nil {
			e.disarm(res.Trial)
			e.Journal.Trial = nil
			res.Trial = nil
			if err := e.Journal.Save(); err != nil {
				return res, err
			}
		}
		return res, e.syncList()
	}
	if why := e.homeProblem(); why != "" {
		return e.fail(res, why)
	}
	if plan.Mode == Degoogle {
		if why := e.checkApps(plan.Protected); why != "" {
			return e.fail(res, why)
		}
	}
	return res, nil
}

// fail undoes this run and reports why.
func (e *Engine) fail(res *Result, why string) (*Result, error) {
	res.RolledBack, res.Why = true, why
	e.say("Problem: %s", why)
	e.say("Turning everything from this run back on.")
	if _, err := e.restore(res.touched); err != nil {
		// The timer on the TV is left running: it finishes the job.
		return res, fmt.Errorf("%s. Rollback did not finish: %w. The timer on the TV, or `tvf undo`, completes it", why, err)
	}
	e.disarm(e.Journal.Trial)
	e.Journal.Trial = nil
	res.Trial = nil
	res.Disabled = nil
	return res, e.Journal.Save()
}

// arm starts the timer on the TV. It runs detached from adb, so it fires
// even if the cable is pulled or this computer goes to sleep.
//
// The timer comes first and the trial's file second: a file without a timer
// always means a trial that lost its timer, never one that is just starting.
func (e *Engine) arm(pkgs []string, d time.Duration) (*Trial, error) {
	t := &Trial{ID: e.newID(), Deadline: e.now().Add(d), Packages: pkgs}
	script := timerScript(trialFile, t.ID, t.Packages, int(d.Round(time.Second)/time.Second))
	out, err := e.Sh.Shell("nohup sh -c '" + script + "' >/dev/null 2>&1 & echo $!")
	if err != nil {
		return nil, err
	}
	pid := strings.TrimSpace(out)
	if _, perr := strconv.Atoi(pid); perr != nil {
		return nil, fmt.Errorf("unexpected answer %q", pid)
	}
	t.PID = pid
	if on, err := e.timerAlive(t); err != nil {
		return nil, err
	} else if !on {
		return nil, errors.New("the timer did not stay running on the TV")
	}
	want := strings.Join(pkgs, " ")
	if _, err := e.Sh.Shell("echo " + want + " > " + openFile(t.ID)); err != nil {
		e.disarm(t)
		return nil, err
	}
	// Without this file the timer would do nothing, so read it back.
	if got, err := e.Sh.Shell("cat " + openFile(t.ID) + " 2>/dev/null || true"); err != nil || strings.TrimSpace(got) != want {
		e.disarm(t)
		return nil, errors.New("the TV did not keep the list of what is on trial")
	}
	if _, err := e.Sh.Shell("echo " + t.ID + " > " + trialFile); err != nil {
		e.disarm(t)
		return nil, err
	}
	return t, nil
}

// timerScript is what the TV runs to end a trial by itself: wait, and if
// nobody has kept the trial, turn its packages back on. The trial's file goes
// only when they are all on, so whatever is left can still be finished.
func timerScript(file, id string, pkgs []string, secs int) string {
	all := strings.Join(pkgs, " ")
	return "sleep " + strconv.Itoa(secs) + "; " +
		"[ -f " + file + "-" + id + " ] || exit 0; " +
		"for p in " + all + "; do pm enable $p; done; " +
		"for p in " + all + "; do pm list packages -e | grep -qx package:$p || exit 0; done; " +
		dropScript(file, id)
}

// dropScript ends a trial's claim on its packages. Somebody else's trial is
// left as it is.
func dropScript(file, id string) string {
	return "rm -f " + file + "-" + id + "; " +
		`[ "$(cat ` + file + ` 2>/dev/null)" = "` + id + `" ] && rm -f ` + file + "; true"
}

// idPattern matches id, but not a command line that holds the pattern. Without
// that, a search of all processes would always find itself.
func idPattern(id string) string { return "[" + id[:1] + "]" + id[1:] }

// timerAlive reports whether the trial's timer is still counting on the TV.
// The id is part of the timer's command line, so another process that
// happens to get the same pid after a restart is not mistaken for it.
func (e *Engine) timerAlive(t *Trial) (bool, error) {
	if _, err := strconv.Atoi(t.PID); err != nil || t.ID == "" {
		return false, nil
	}
	return e.alive("if grep -q " + idPattern(t.ID) + " /proc/" + t.PID + "/cmdline 2>/dev/null; then echo alive; else echo dead; fi")
}

var trialID = regexp.MustCompile(`^[0-9a-f]{8,64}$`)

// timerRunning reports whether any process on the TV still carries the trial
// id in its command line. Anything that is not one of tvf's ids is not a
// timer.
func (e *Engine) timerRunning(id string) (bool, error) {
	if !trialID.MatchString(id) {
		return false, nil
	}
	return e.alive("if grep -lq " + idPattern(id) + " /proc/[0-9]*/cmdline 2>/dev/null; then echo alive; else echo dead; fi")
}

// alive tells a timer that is gone from a TV that did not answer.
func (e *Engine) alive(cmd string) (bool, error) {
	out, err := e.Sh.Shell(cmd)
	if err != nil {
		return false, err
	}
	switch strings.TrimSpace(out) {
	case "alive":
		return true, nil
	case "dead":
		return false, nil
	}
	return false, fmt.Errorf("could not see whether the timer is running: %s", firstLine(out, nil))
}

// disarm makes a trial's timer harmless: it only acts while the trial's file
// is there. After a restart the timer's number can belong to another process,
// so that one is only ended when it carries the trial's id.
func (e *Engine) disarm(t *Trial) {
	if t == nil || t.ID == "" {
		return
	}
	_, _ = e.Sh.Shell(dropScript(trialFile, t.ID))
	if _, err := strconv.Atoi(t.PID); err == nil {
		_, _ = e.Sh.Shell("grep -q " + idPattern(t.ID) + " /proc/" + t.PID + "/cmdline 2>/dev/null && kill " + t.PID + "; true")
	}
}

// trialOnDevice returns the id of the trial the TV is still counting down.
func (e *Engine) trialOnDevice() (string, error) {
	out, err := e.Sh.Shell("cat " + trialFile + " 2>/dev/null || true")
	return strings.TrimSpace(out), err
}

// trials returns every trial on the TV that nobody has kept, with its packages.
func (e *Engine) trials() (map[string][]string, error) {
	out, err := e.Sh.Shell(cmdTrials)
	if err != nil {
		return nil, err
	}
	m := map[string][]string{}
	for _, line := range strings.Split(out, "\n") {
		f := strings.Fields(line)
		if len(f) == 0 {
			continue
		}
		if id, ok := strings.CutPrefix(f[0], trialFile+"-"); ok && id != "" {
			m[id] = f[1:]
		}
	}
	return m, nil
}

// finishOthers ends trials that were started elsewhere and lost their timer:
// nobody kept them, so their packages go back on.
func (e *Engine) finishOthers() error {
	open, err := e.trials()
	if err != nil {
		return err
	}
	for id, pkgs := range open {
		if !trialID.MatchString(id) || e.Journal.Trial != nil && e.Journal.Trial.ID == id {
			continue
		}
		if on, err := e.timerRunning(id); err != nil {
			return err
		} else if on {
			continue
		}
		e.say("A trial lost its timer (the TV was probably restarted). Turning its packages back on.")
		if _, err := e.restore(pkgs); err != nil {
			return err
		}
		if _, err := e.Sh.Shell(dropScript(trialFile, id)); err != nil {
			return err
		}
	}
	return nil
}

// Confirm keeps the changes on trial.
func (e *Engine) Confirm() error {
	if err := e.Reconcile(); err != nil {
		return err
	}
	t := e.Journal.Trial
	if t == nil {
		return errors.New("nothing is waiting for confirmation. If a trial ran out, the TV already put everything back")
	}
	e.disarm(t)
	open, err := e.trials()
	if err != nil {
		return err
	}
	id, err := e.trialOnDevice()
	if err != nil {
		return err
	}
	if _, still := open[t.ID]; still || id == t.ID {
		return errors.New("could not cancel the timer on the TV")
	}
	e.Journal.Trial = nil
	if err := e.Journal.Save(); err != nil {
		return err
	}
	// The timer may have run out in the same moment.
	before := len(e.Journal.Off())
	if err := e.Reconcile(); err != nil {
		return err
	}
	if n := before - len(e.Journal.Off()); n > 0 {
		return fmt.Errorf("the trial ran out while you confirmed it: %d package(s) are on again. `tvf status` lists what is still off", n)
	}
	return nil
}

// Undo turns packages back on. With no packages it reverts everything tvf
// turned off. It returns the packages it restored.
func (e *Engine) Undo(pkgs []string) ([]string, error) {
	all := len(pkgs) == 0
	ours := e.Journal.Off()
	// A journal from another computer: fall back to the list on the TV.
	// Without that list nobody can say that everything is back on.
	out, err := e.Sh.Shell(cmdList)
	if err != nil {
		return nil, err
	}
	listed := set(ours)
	for _, p := range strings.Fields(out) {
		if ValidPackage(p) && !listed[p] {
			listed[p] = true
			ours = append(ours, p)
		}
	}
	if all {
		pkgs = ours
	} else {
		// Undo only undoes: it never switches on what someone else turned off.
		have := set(ours)
		if t := e.Journal.Trial; t != nil {
			for _, p := range t.Packages {
				have[p] = true
			}
		}
		for _, p := range pkgs {
			if !have[p] {
				return nil, fmt.Errorf("%s was not turned off by tvf, so undo leaves it alone", p)
			}
		}
	}
	restored, err := e.restore(pkgs)
	if err != nil {
		return restored, err
	}
	// The timer is stopped only once nothing it covers is still off, so a
	// half-finished undo is still finished by the TV.
	if t := e.Journal.Trial; t != nil {
		stillOff := set(e.Journal.Off())
		covered := false
		for _, p := range t.Packages {
			covered = covered || stillOff[p]
		}
		if !covered {
			e.disarm(t)
			e.Journal.Trial = nil
		}
	}
	return restored, e.Journal.Save()
}

// restore turns the given packages back on and records it.
func (e *Engine) restore(pkgs []string) ([]string, error) {
	var restored, problems []string
	for _, p := range pkgs {
		if !ValidPackage(p) {
			continue
		}
		off, err := e.isDisabled(p)
		if err != nil {
			return restored, err
		}
		if off {
			out, err := e.Sh.Shell("pm enable " + p)
			if still, verr := e.isDisabled(p); verr != nil {
				return restored, verr
			} else if still {
				problems = append(problems, p+": "+firstLine(out, err))
				continue
			}
			restored = append(restored, p)
			e.say("  on    %s", p)
		}
		if ent := e.Journal.entry(p); ent != nil {
			ent.State = StateRestored
		}
	}
	if err := e.Journal.Save(); err != nil {
		return restored, err
	}
	if err := e.syncList(); err != nil {
		return restored, err
	}
	if len(problems) > 0 {
		return restored, fmt.Errorf("could not turn back on: %s", strings.Join(problems, "; "))
	}
	return restored, nil
}

// Reconcile brings the journal in line with the TV. The TV is the truth: a
// timer may have fired, or the owner may have changed things by hand.
func (e *Engine) Reconcile() error {
	out, err := e.Sh.Shell(cmdDisabled)
	if err != nil {
		return err
	}
	disabled := parsePackages(out)
	changed := false
	for i := range e.Journal.Entries {
		ent := &e.Journal.Entries[i]
		if (ent.State == StateDisabled || ent.State == StatePending) && !disabled[ent.Package] {
			ent.State = StateRestored
			ent.Note = "found on again"
			changed = true
		} else if ent.State == StatePending && disabled[ent.Package] {
			ent.State = StateDisabled
			changed = true
		}
	}
	if t := e.Journal.Trial; t != nil {
		id, err := e.trialOnDevice()
		if err != nil {
			return err
		}
		alive, err := e.timerAlive(t)
		if err != nil {
			return err
		}
		switch {
		case id != t.ID:
			// The timer fired and put everything back, or its file was lost
			// or replaced. Only the first leaves nothing off, so check: an
			// unconfirmed trial must never end with its packages still off.
			var left []string
			for _, p := range t.Packages {
				if disabled[p] {
					left = append(left, p)
				}
			}
			if len(left) > 0 {
				e.say("The trial ended without the TV turning everything back on. Turning %d package(s) back on now.", len(left))
				if _, err := e.restore(left); err != nil {
					return err
				}
			}
			e.disarm(t)
			e.Journal.Trial = nil
			changed = true
		case !alive:
			// The timer is gone but its work is not done: the TV was
			// restarted. An unconfirmed trial always ends in a rollback,
			// so do what the timer would have done.
			e.say("The safety timer was lost (the TV was probably restarted). Turning the trial's packages back on.")
			if _, err := e.restore(t.Packages); err != nil {
				return err
			}
			e.disarm(t)
			e.Journal.Trial = nil
			changed = true
		}
	}
	if changed {
		if err := e.Journal.Save(); err != nil {
			return err
		}
		if err := e.syncList(); err != nil {
			return err
		}
	}
	if err := e.finishOthers(); err != nil {
		return err
	}
	return e.wiredHome(disabled)
}

// wiredHome turns Google's home screen back on when a TV that was cleaned on
// an older Android has since been updated to one that crashes without it.
func (e *Engine) wiredHome(disabled map[string]bool) error {
	if !disabled[googleHome] {
		return nil
	}
	out, err := e.Sh.Shell(cmdSDK)
	if err != nil {
		return err
	}
	if sdk, _ := strconv.Atoi(strings.TrimSpace(out)); sdk < 34 {
		return nil
	}
	if out, err = e.Sh.Shell(cmdList); err != nil {
		return err
	}
	if !set(append(e.Journal.Off(), strings.Fields(out)...))[googleHome] {
		return nil
	}
	e.say("This TV now runs Android 14 or newer, where some TVs crash without Google's home screen. Turning it back on.")
	_, err = e.restore([]string{googleHome})
	return err
}

// syncList rewrites the list on the TV: what this journal has off, and what
// others put there that is still off. The TV app keeps the same list, and
// undo can no longer find what falls off it.
func (e *Engine) syncList() error {
	out, err := e.Sh.Shell(cmdList)
	if err != nil {
		return err
	}
	now, err := e.Sh.Shell(cmdDisabled)
	if err != nil {
		return err
	}
	disabled, off := parsePackages(now), e.Journal.Off()
	have := set(off)
	for _, p := range strings.Fields(out) {
		if ValidPackage(p) && disabled[p] && !have[p] {
			have[p] = true
			off = append(off, p)
		}
	}
	if len(off) == 0 {
		_, err := e.Sh.Shell("rm -f " + listFile)
		return err
	}
	_, err = e.Sh.Shell("echo '" + strings.Join(off, " ") + "' | tr ' ' '\\n' > " + listFile)
	return err
}

func (e *Engine) isDisabled(pkg string) (bool, error) {
	out, err := e.Sh.Shell(cmdDisabled)
	if err != nil {
		return false, err
	}
	return parsePackages(out)[pkg], nil
}

// homeProblem returns a reason if the Home button no longer leads anywhere.
func (e *Engine) homeProblem() string {
	out, err := e.Sh.Shell(cmdHome)
	if err != nil {
		return "could not check the home screen: " + err.Error()
	}
	c := parseComponents(out)
	if len(c) == 0 {
		return "the TV has no home screen left"
	}
	if fallback, listed := fallbackHomes[c[0]]; listed && fallback {
		return "the TV fell back to its placeholder home screen"
	}
	return ""
}

// checkApps opens each protected app and makes sure it comes to the front
// and stays there. It cannot tell whether a video plays; the owner confirms
// that part during the trial.
func (e *Engine) checkApps(apps []known.App) string {
	wait := e.AppWait
	if wait == 0 {
		wait = 45 * time.Second
	}
	const step = 3 * time.Second
	defer func() { _, _ = e.Sh.Shell("input keyevent KEYCODE_HOME") }()
	for _, a := range apps {
		if !ValidPackage(a.Package) {
			continue
		}
		e.say("Opening %s to check it still starts...", a.Name)
		_, _ = e.Sh.Shell("monkey -p " + a.Package + " -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1 || monkey -p " + a.Package + " -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true")
		// The TV is busy right after packages are turned off, so give the
		// app time. It passes once it is in front on two checks in a row.
		inFront, front := 0, ""
		for waited := time.Duration(0); waited < wait && inFront < 2; waited += step {
			e.sleep(step)
			pid, _ := e.Sh.Shell("pidof " + a.Package + " || true")
			focus, _ := e.Sh.Shell("dumpsys window | grep mCurrentFocus || true")
			front = strings.TrimSpace(focus)
			if strings.TrimSpace(pid) != "" && strings.Contains(focus, a.Package+"/") {
				inFront++
			} else {
				inFront = 0
			}
		}
		if inFront < 2 {
			return fmt.Sprintf("%s did not open (on screen instead: %s)", a.Name, front)
		}
	}
	return ""
}

// Status describes what tvf has turned off on this TV.
func (e *Engine) Status(w io.Writer) error {
	if err := e.Reconcile(); err != nil {
		return err
	}
	off := e.Journal.Off()
	if len(off) == 0 {
		fmt.Fprintln(w, "tvf has nothing turned off on this TV.")
		return nil
	}
	fmt.Fprintf(w, "Turned off by tvf (%d):\n", len(off))
	for i := len(off) - 1; i >= 0; i-- {
		fmt.Fprintf(w, "  %s\n", off[i])
	}
	if t := e.Journal.Trial; t != nil {
		left := t.Deadline.Sub(e.now()).Round(time.Second)
		if left < 0 {
			left = 0
		}
		fmt.Fprintf(w, "\nOn trial: the TV turns %d package(s) back on in about %s unless you run `tvf confirm`.\n", len(t.Packages), left)
	}
	return nil
}

func firstLine(out string, err error) string {
	for _, l := range strings.Split(out, "\n") {
		if l = strings.TrimSpace(l); l != "" {
			if len(l) > 160 {
				l = l[:160]
			}
			return l
		}
	}
	if err != nil {
		return err.Error()
	}
	return "no reason given"
}
