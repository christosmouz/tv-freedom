// Package known classifies Android TV packages.
//
// Every entry must be something anyone can observe on their own TV (package
// names from `pm list packages`, public documentation). Vendor entries name
// the public page they were read from in Source. Most were reported by owners
// of those sets and have not been tested by this project: anything with a
// reported side effect is optional, and every run is a trial that the TV
// itself undoes.
package known

import (
	_ "embed"
	"encoding/json"
	"sort"
	"strings"
)

// Category of a package.
type Category string

const (
	ACR       Category = "acr"       // automatic content recognition
	Ads       Category = "ads"       // ad delivery, sponsored rows
	Telemetry Category = "telemetry" // analytics, usage reporting
	Voice     Category = "voice"     // always-available voice assistants
	Bloat     Category = "bloat"     // preinstalled, harmless but unwanted
	Google    Category = "google"    // Google account and store plumbing
	Updater   Category = "updater"   // the maker's own firmware updater
	Keep      Category = "keep"      // needed: do not remove
)

// Level says which debloat mode removes a package.
type Level string

const (
	// LevelNone: never removed by tvf.
	LevelNone Level = ""
	// LevelStandard: removed by default. Nothing a streaming app depends on.
	LevelStandard Level = "standard"
	// LevelOptional: removed only when the owner names it.
	LevelOptional Level = "optional"
	// LevelDegoogle: removed only in de-Google mode, always as a trial.
	LevelDegoogle Level = "degoogle"
	// LevelUpdates: removed only when the owner asks for no updates at all.
	// Security fixes stop with it, so no other mode ever includes it.
	LevelUpdates Level = "updates"
	// LevelBuiltin: watches or reports, but also does a job the TV needs, so
	// tvf never removes it. It is named so the owner knows it is there.
	LevelBuiltin Level = "builtin"
)

// Entry is one known package.
type Entry struct {
	Package  string   `json:"package"`
	Category Category `json:"category"`
	Note     string   `json:"note"`
	// Level is the debloat mode that removes it. Empty means never.
	Level Level `json:"level,omitempty"`
	// Requires names a stand-in that must exist first: "home" (another home
	// screen), "assistant" (another default assistant), "youtube" (another
	// YouTube client) or "screensaver" (another screensaver is set).
	Requires string `json:"requires,omitempty"`
	// NotOn are makes whose owners lost something they need without it, as
	// the TV itself names its manufacturer. It is never turned off there.
	NotOn []string `json:"not_on,omitempty"`
	// Affects says where a side effect shows, in the words of Areas. Empty
	// means that none is known, which is not a promise that there is none.
	Affects []string `json:"affects,omitempty"`
	// Breaks is that side effect in one sentence, for the owner.
	Breaks string `json:"breaks,omitempty"`
	// Brands are the makes it has been seen on. "Any" means not tied to one.
	Brands []string `json:"brands,omitempty"`
	// Source is the public page the package name and its effect were read from.
	Source string `json:"source,omitempty"`
	// Reports is how many owners' published lists for real TVs turn it off.
	Reports int `json:"reports,omitempty"`
}

// Fits reports whether the entry may be turned off on a TV of this make. A
// TV that does not say its make is treated as one of those it must stay on.
func (e Entry) Fits(maker string) bool {
	for _, m := range e.NotOn {
		if maker == "" || strings.EqualFold(m, maker) {
			return false
		}
	}
	return true
}

// Areas are the places a side effect can show. The TV app looks a fault up by
// them, so a new word here needs a place there too.
var Areas = []string{"buttons", "cast", "voice", "usb", "network", "screensaver", "apps", "home", "picture", "other"}

// Quiet reports whether the entry can go without anything known to stop: the
// only kind the TV app picks by itself.
func (e Entry) Quiet() bool {
	return e.Level == LevelStandard && e.Requires == "" && len(e.Affects) == 0
}

// App is a streaming app that must keep working.
type App struct {
	Package string `json:"package"`
	Name    string `json:"name"`
}

// Match is a classification result.
type Match struct {
	Category Category `json:"category"`
	Note     string   `json:"note"`
	Known    bool     `json:"known"` // false = name heuristic only
}

//go:embed packages.json
var raw []byte

//go:embed apps.json
var rawApps []byte

var db map[string]Entry

var apps struct {
	Replacements map[string][]string `json:"replacements"`
	Protected    []App               `json:"protected"`
}

func init() {
	var entries []Entry
	if err := json.Unmarshal(raw, &entries); err != nil {
		panic("known/packages.json: " + err.Error())
	}
	db = make(map[string]Entry, len(entries))
	for _, e := range entries {
		db[e.Package] = e
	}
	if err := json.Unmarshal(rawApps, &apps); err != nil {
		panic("known/apps.json: " + err.Error())
	}
}

// Entries returns every catalog entry, sorted by package name.
func Entries() []Entry {
	out := make([]Entry, 0, len(db))
	for _, e := range db {
		out = append(out, e)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Package < out[j].Package })
	return out
}

// Lookup returns the catalog entry for pkg.
func Lookup(pkg string) (Entry, bool) {
	e, ok := db[pkg]
	return e, ok
}

// Replacements lists packages that can stand in for a role such as "youtube".
func Replacements(role string) []string { return apps.Replacements[role] }

// Protected lists streaming apps that a debloat must not break.
func Protected() []App { return append([]App(nil), apps.Protected...) }

// heuristics: name segments that suggest a package is worth a look.
// Short tokens must match a whole segment or a segment prefix/suffix;
// long tokens may appear anywhere in a segment.
var heuristics = []struct {
	token  string
	short  bool
	suffix bool // short token may also end a segment (tvacr)
	cat    Category
	note   string
}{
	{"acr", true, true, ACR, "name suggests content recognition"},
	{"alphonso", false, false, ACR, "name matches a known ACR vendor"},
	{"samba", false, false, ACR, "name matches a known ACR vendor"},
	{"inscape", false, false, ACR, "name matches a known ACR vendor"},
	{"anoki", false, false, ACR, "name matches a known ACR vendor"},
	{"ads", true, false, Ads, "name suggests ad delivery"},
	{"advert", false, false, Ads, "name suggests ad delivery"},
	{"adservice", false, false, Ads, "name suggests ad delivery"},
	{"analytics", false, false, Telemetry, "name suggests analytics"},
	{"telemetry", false, false, Telemetry, "name suggests telemetry"},
	{"tracker", false, false, Telemetry, "name suggests tracking"},
	{"bigdata", false, false, Telemetry, "name suggests data collection"},
	{"datacollect", false, false, Telemetry, "name suggests data collection"},
}

// Classify returns a match for pkg, or nil if nothing is known about it.
func Classify(pkg string) *Match {
	if e, ok := db[pkg]; ok {
		return &Match{Category: e.Category, Note: e.Note, Known: true}
	}
	segs := strings.FieldsFunc(strings.ToLower(pkg), func(r rune) bool { return r == '.' || r == '_' || r == '-' })
	// Skip the reverse-domain prefix (com.vendor) to avoid matching vendor names.
	if len(segs) > 2 {
		segs = segs[2:]
	}
	for _, h := range heuristics {
		for _, s := range segs {
			hit := false
			if h.short {
				hit = s == h.token ||
					strings.HasPrefix(s, h.token) && isServiceSuffix(s[len(h.token):]) ||
					h.suffix && strings.HasSuffix(s, h.token)
			} else {
				hit = strings.Contains(s, h.token)
			}
			if hit {
				return &Match{Category: h.cat, Note: h.note, Known: false}
			}
		}
	}
	return nil
}

func isServiceSuffix(s string) bool {
	switch s {
	case "", "service", "svc", "sdk", "agent", "core", "client", "manager":
		return true
	}
	return false
}
