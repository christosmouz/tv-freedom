package debloat

import (
	"strings"
	"testing"
	"time"
)

const appPkg = "com.google.android.feedback" // turned off and kept by the TV app

func off(tv *fakeTV, ps ...string) {
	for _, p := range ps {
		tv.installed[p] = true
		tv.disabled[p] = true
		tv.files[listFile] += p + "\n"
	}
}

// F: tvf rewrites the shared list from its own journal, so what the TV app turned off is forgotten.
func TestReviewSharedListKeepsTheAppsEntries(t *testing.T) {
	tv := newTV()
	off(tv, appPkg)
	e := engine(t, tv)
	p := plan(t, tv, Options{Also: []string{"com.google.android.apps.mediashell"}})
	if _, err := e.Apply(p, 10*time.Minute); err != nil {
		t.Fatal(err)
	}
	tv.fire()
	if err := e.Reconcile(); err != nil { // any next command, `tvf status` for one
		t.Fatal(err)
	}
	if !tv.disabled[appPkg] {
		t.Fatal("setup: expected the app's package to be off still")
	}
	if !strings.Contains(tv.files[listFile], appPkg) {
		t.Errorf("%s is still off but no longer in %s", appPkg, listFile)
	}
	back, err := e.Undo(nil)
	if err != nil {
		t.Fatal(err)
	}
	if tv.disabled[appPkg] {
		t.Errorf("tvf undo restored %v and left %s off", back, appPkg)
	}
}

// F: the app's apply writes its own id over a running tvf trial (Cleanup.kt:253 has no check).
func TestReviewAppTrialOverARunningTvfTrial(t *testing.T) {
	tv := newTV()
	e := engine(t, tv)
	if _, err := e.Apply(plan(t, tv, Options{}), 10*time.Minute); err != nil {
		t.Fatal(err)
	}
	tv.files[trialFile] = "aaaaaaaaaaaaaaaa\n" // what Cleanup.apply does first
	tv.fire()                                  // tvf's timer runs out
	if n := len(tv.disabled); n > 0 {
		t.Errorf("tvf's timer ran out unconfirmed and %d packages are still off", n)
	}
}

// F: a restart in a tvf trial leaves everything off until somebody runs tvf again.
func TestReviewRestartInATvfTrial(t *testing.T) {
	tv := newTV()
	e := engine(t, tv)
	if _, err := e.Apply(plan(t, tv, Options{Mode: Degoogle}), 10*time.Minute); err != nil {
		t.Fatal(err)
	}
	tv.reboot()
	tv.fire()
	if n := len(tv.disabled); n > 0 {
		t.Errorf("after a restart and the end of the trial %d packages are off, Play Services among them: %v", n, tv.disabled["com.google.android.gms"])
	}
}
