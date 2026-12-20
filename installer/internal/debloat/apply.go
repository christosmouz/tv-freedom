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
// up exactly as it was, even if this computer is gone by then.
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
	if id, err := e.trialOnDevice(); err != nil {
		return nil, err
	} else if id != "" && e.timerRunning(id) {
		return nil, ErrForeignTrial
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
			e.disarm()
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
			e.disarm()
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
	e.disarm()
	e.Journal.Trial = nil
	res.Trial = nil
	res.Disabled = nil
	return res, e.Journal.Save()
}

// arm starts the timer on the TV. It runs detached from adb, so it fires
// even if the cable is pulled or this computer goes to sleep.
func (e *Engine) arm(pkgs []string, d time.Duration) (*Trial, error) {
	t := &Trial{ID: e.newID(), Deadline: e.now().Add(d), Packages: pkgs}
	if _, err := e.Sh.Shell("echo " + t.ID + " > " + trialFile); err != nil {
		return nil, err
	}
	script := timerScript(trialFile, t.ID, t.Packages, int(d.Round(time.Second)/time.Second))
	out, err := e.Sh.Shell("nohup sh -c '" + script + "' >/dev/null 2>&1 & echo $!")
	if err != nil {
		e.disarm()
		return nil, err
	}
	pid := strings.TrimSpace(out)
	if _, perr := strconv.Atoi(pid); perr != nil {
		e.disarm()
		return nil, fmt.Errorf("unexpected answer %q", pid)
	}
	t.PID = pid
	if !e.timerAlive(t) {
		e.disarm()
		return nil, errors.New("the timer did not stay running on the TV")
	}
	return t, nil
}

// timerScript is what the TV runs to end a trial by itself: wait, and if the
// trial file still names this trial, turn its packages back on.
func timerScript(file, id string, pkgs []string, secs int) string {
	return "sleep " + strconv.Itoa(secs) + "; " +
		`[ "$(cat ` + file + ` 2>/dev/null)" = "` + id + `" ] || exit 0; ` +
		"for p in " + strings.Join(pkgs, " ") + "; do pm enable $p; done; " +
		"rm -f " + file
}

// timerAlive reports whether the trial's timer is still counting on the TV.
// The id is part of the timer's command line, so another process that
// happens to get the same pid after a restart is not mistaken for it.
func (e *Engine) timerAlive(t *Trial) bool {
	if _, err := strconv.Atoi(t.PID); err != nil {
		return false
	}
	out, err := e.Sh.Shell("if grep -q " + t.ID + " /proc/" + t.PID + "/cmdline 2>/dev/null; then echo alive; else echo dead; fi")
	return err == nil && strings.TrimSpace(out) == "alive"
}

var trialID = regexp.MustCompile(`^[0-9a-f]{8,64}$`)

// timerRunning reports whether any process on the TV still carries the trial
// id in its command line. Anything that is not one of tvf's ids is not a
// timer.
func (e *Engine) timerRunning(id string) bool {
	if !trialID.MatchString(id) {
		return false
	}
	out, err := e.Sh.Shell("if grep -lq " + id + " /proc/[0-9]*/cmdline 2>/dev/null; then echo alive; else echo dead; fi")
	return err == nil && strings.TrimSpace(out) == "alive"
}

// disarm makes any running timer harmless: it only acts while its id is in
// the trial file.
func (e *Engine) disarm() {
	_, _ = e.Sh.Shell("rm -f " + trialFile)
	// Tidy up the sleeping timer too. It would do nothing anyway.
	if t := e.Journal.Trial; t != nil {
		if _, err := strconv.Atoi(t.PID); err == nil {
			_, _ = e.Sh.Shell("kill " + t.PID + " 2>/dev/null || true")
		}
	}
}

// trialOnDevice returns the id of the trial the TV is still counting down.
func (e *Engine) trialOnDevice() (string, error) {
	out, err := e.Sh.Shell("cat " + trialFile + " 2>/dev/null || true")
	return strings.TrimSpace(out), err
}

// Confirm keeps the changes on trial.
func (e *Engine) Confirm() error {
	if err := e.Reconcile(); err != nil {
		return err
	}
	if e.Journal.Trial == nil {
		return errors.New("nothing is waiting for confirmation. If a trial ran out, the TV already put everything back")
	}
	e.disarm()
	id, err := e.trialOnDevice()
	if err != nil {
		return err
	}
	if id != "" {
		return errors.New("could not cancel the timer on the TV")
	}
	e.Journal.Trial = nil
	return e.Journal.Save()
}

// Undo turns packages back on. With no packages it reverts everything tvf
// turned off. It returns the packages it restored.
func (e *Engine) Undo(pkgs []string) ([]string, error) {
	all := len(pkgs) == 0
	ours := e.Journal.Off()
	// A journal from another computer: fall back to the list on the TV.
	if out, err := e.Sh.Shell("cat " + listFile + " 2>/dev/null || true"); err == nil {
		have := set(ours)
		for _, p := range strings.Fields(out) {
			if ValidPackage(p) && !have[p] {
				have[p] = true
				ours = append(ours, p)
			}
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
			e.disarm()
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
			if _, err := strconv.Atoi(t.PID); err == nil {
				_, _ = e.Sh.Shell("kill " + t.PID + " 2>/dev/null || true")
			}
			e.Journal.Trial = nil
			changed = true
		case !e.timerAlive(t):
			// The timer is gone but its work is not done: the TV was
			// restarted. An unconfirmed trial always ends in a rollback,
			// so do what the timer would have done.
			e.say("The safety timer was lost (the TV was probably restarted). Turning the trial's packages back on.")
			if _, err := e.restore(t.Packages); err != nil {
				return err
			}
			e.disarm()
			e.Journal.Trial = nil
			changed = true
		}
	}
	if !changed {
		return nil
	}
	if err := e.Journal.Save(); err != nil {
		return err
	}
	return e.syncList()
}

// syncList rewrites the list on the TV to match the journal.
func (e *Engine) syncList() error {
	off := e.Journal.Off()
	if len(off) == 0 {
		_, err := e.Sh.Shell("rm -f " + listFile)
		return err
	}
	_, err := e.Sh.Shell("echo '" + strings.Join(off, " ") + "' | tr ' ' '\\n' > " + listFile)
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
