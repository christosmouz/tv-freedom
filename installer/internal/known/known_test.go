package known

import (
	"strings"
	"testing"
)

func TestClassify(t *testing.T) {
	cases := []struct {
		pkg   string
		want  Category
		known bool
	}{
		{"com.google.android.katniss", Voice, true},
		{"com.google.android.tv.remote.service", Keep, true},
		{"com.vendor.acrservice", ACR, false},
		{"com.vendor.tv.acr", ACR, false},
		{"com.vendor.alphonsoagent", ACR, false},
		{"com.vendor.adservice", Ads, false},
		{"com.vendor.analytics.core", Telemetry, false},
	}
	for _, c := range cases {
		m := Classify(c.pkg)
		if m == nil || m.Category != c.want || m.Known != c.known {
			t.Errorf("%s: got %+v, want %s known=%v", c.pkg, m, c.want, c.known)
		}
	}
	// Must not match: vendor prefix, unrelated words containing short tokens.
	for _, pkg := range []string{
		"com.acr.player",        // "acr" in the vendor prefix
		"com.example.loadsheet", // "ads" inside a word
		"com.example.acrobat",   // "acr" prefix of a longer word
		"com.example.roads",     // "ads" suffix of a real word
		"com.android.providers.downloads",
		"com.android.providers.downloads.ui",
	} {
		if m := Classify(pkg); m != nil {
			t.Errorf("%s: false positive %+v", pkg, m)
		}
	}
}

func TestCatalogEntriesAreComplete(t *testing.T) {
	acr := 0
	for _, e := range Entries() {
		if e.Note == "" {
			t.Errorf("%s: no note", e.Package)
		}
		if e.Category == Keep && e.Level != LevelNone {
			t.Errorf("%s: a needed package must never have a removal level", e.Package)
		}
		if e.Category != Keep && e.Level == LevelNone {
			t.Errorf("%s: no removal level", e.Package)
		}
		// Anything that is not Google's own must say where it was read.
		if !strings.HasPrefix(e.Package, "com.google.") && !strings.HasPrefix(e.Package, "com.android.vending") && e.Source == "" {
			t.Errorf("%s: vendor entry without a public source", e.Package)
		}
		if e.Source != "" && !strings.HasPrefix(e.Source, "https://") {
			t.Errorf("%s: source is not a link", e.Package)
		}
		if e.Source != "" && len(e.Brands) == 0 {
			t.Errorf("%s: no brand", e.Package)
		}
		if e.Category == ACR {
			acr++
		}
	}
	if acr < 10 {
		t.Errorf("only %d content-recognition packages in the catalog", acr)
	}
}

func TestContentRecognitionIsKnownPerBrand(t *testing.T) {
	for pkg, want := range map[string]Level{
		"tv.samba.ssm":                   LevelStandard, // Sony, Philips
		"com.hisense.evservice":          LevelStandard,
		"tv.anoki.acr.controller":        LevelStandard, // Sharp, Thomson
		"tv.alphonso.alphonso_eula":      LevelStandard, // Xiaomi
		"tv.inscape.tvclient.inscapeacr": LevelStandard, // Philips
		"com.amazon.tv.acr":              LevelStandard, // Fire TV
	} {
		e, ok := Lookup(pkg)
		if !ok || e.Category != ACR || e.Level != want {
			t.Errorf("%s: got %+v, want acr at level %q", pkg, e, want)
		}
	}
}

// tvf only knows these checks. Any other word is a guard that would not run.
func TestRequiresIsAKnownCheck(t *testing.T) {
	for _, e := range Entries() {
		switch e.Requires {
		case "", "home", "assistant", "youtube", "screensaver":
		default:
			t.Errorf("%s: unknown requires %q", e.Package, e.Requires)
		}
	}
}

func TestUpdatersStandApart(t *testing.T) {
	n := 0
	for _, e := range Entries() {
		if (e.Category == Updater) != (e.Level == LevelUpdates) {
			t.Errorf("%s: an updater and only an updater has the level %q", e.Package, LevelUpdates)
		}
		if e.Category != Updater {
			continue
		}
		n++
		if e.Reports == 0 || !strings.HasSuffix(e.Source, "/debloat.txt") {
			t.Errorf("%s: no owner's list that turns it off", e.Package)
		}
		if strings.HasPrefix(e.Package, "com.google.") || strings.HasPrefix(e.Package, "com.android.") {
			t.Errorf("%s: Google's own parts are never an updater to turn off", e.Package)
		}
	}
	if n == 0 {
		t.Error("no updaters in the catalog")
	}
}

// The TV app picks by itself only what has no known side effect. Whatever a
// note admits to has to be in the fields the app reads.
func TestSideEffectsAreSaid(t *testing.T) {
	area := map[string]bool{}
	for _, a := range Areas {
		area[a] = true
	}
	quiet := 0
	for _, e := range Entries() {
		if (len(e.Affects) == 0) != (e.Breaks == "") {
			t.Errorf("%s: affects and breaks belong together", e.Package)
		}
		for _, a := range e.Affects {
			if !area[a] {
				t.Errorf("%s: unknown area %q", e.Package, a)
			}
		}
		if e.Requires != "" && len(e.Affects) == 0 {
			t.Errorf("%s: something has to stand in for it, so something stops", e.Package)
		}
		if len(e.Affects) > 0 && e.Level != LevelStandard && e.Level != LevelOptional {
			t.Errorf("%s: a side effect on something the TV app never offers", e.Package)
		}
		if strings.HasSuffix(e.Breaks, ".") || strings.Contains(e.Breaks, e.Package) {
			t.Errorf("%s: %q is not a plain line", e.Package, e.Breaks)
		}
		if e.Quiet() {
			quiet++
			for _, w := range []string{"stop", "Keep it", "Needed", "without it", "may need"} {
				if strings.Contains(e.Note, w) {
					t.Errorf("%s: its note admits to an effect: %q", e.Package, e.Note)
				}
			}
		}
	}
	if quiet < 80 {
		t.Errorf("only %d entries without a known side effect", quiet)
	}
}
