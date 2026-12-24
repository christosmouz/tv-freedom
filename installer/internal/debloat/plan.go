package debloat

import (
	"fmt"
	"io"
	"sort"
	"strings"

	"github.com/christosmouz/tv-freedom/installer/internal/known"
)

// Mode picks how far a debloat goes.
type Mode string

const (
	// Standard turns off ads, telemetry and the Google assistant. It leaves
	// Play Services, the Google Services Framework and the Play Store alone,
	// so streaming apps that depend on them are not affected.
	Standard Mode = "standard"
	// Degoogle also turns off Play Services and the Play Store.
	Degoogle Mode = "degoogle"
)

// Options are the owner's choices.
type Options struct {
	Mode Mode
	Also []string // optional catalog packages to turn off as well
	Keep []string // packages to leave alone
	// Thorough also takes every optional package: preinstalled apps that do
	// no harm but that nobody asked for. Still a trial, still undone by undo.
	Thorough bool
	// NoUpdates also takes the maker's own firmware updater. Security fixes
	// stop with it, so nothing else ever implies it.
	NoUpdates bool
	Protect   []string // extra apps that must keep working
}

// Step is one package to turn off.
type Step struct {
	Package  string         `json:"package"`
	Category known.Category `json:"category"`
	Level    known.Level    `json:"level"`
	Note     string         `json:"note"`
	// Breaks is what is known to stop with it. Empty when nothing is.
	Breaks string `json:"breaks,omitempty"`
	// Reports is how many owners' published lists for real TVs turn it off.
	Reports int `json:"reports,omitempty"`
}

// evidence says how well tried a step is, where the catalog knows.
func (s Step) evidence() string {
	if s.Reports == 0 {
		return ""
	}
	return fmt.Sprintf(" (off on %d owners' TVs)", s.Reports)
}

// Skip is a package the plan leaves alone, with the reason.
type Skip struct {
	Package string `json:"package"`
	Reason  string `json:"reason"`
}

// Plan is what a run would do.
type Plan struct {
	Mode       Mode        `json:"mode"`
	Steps      []Step      `json:"steps"`
	Skipped    []Skip      `json:"skipped,omitempty"`
	Optional   []Step      `json:"optional,omitempty"`  // available with -also
	Protected  []known.App `json:"protected,omitempty"` // installed apps that must keep working
	AlreadyOff int         `json:"already_off"`
}

// Build works out what to turn off. It reads nothing and changes nothing.
func Build(st *State, opt Options) (*Plan, error) {
	if opt.Mode == "" {
		opt.Mode = Standard
	}
	if opt.Mode != Standard && opt.Mode != Degoogle {
		return nil, fmt.Errorf("unknown mode %q: use standard or degoogle", opt.Mode)
	}
	also, keep := set(opt.Also), set(opt.Keep)
	for p := range also {
		e, ok := known.Lookup(p)
		switch {
		case !ok || e.Level == known.LevelNone || e.Level == known.LevelBuiltin:
			return nil, fmt.Errorf("%s is not something tvf removes. It only touches packages in its catalog", p)
		case e.Level == known.LevelDegoogle && opt.Mode != Degoogle:
			return nil, fmt.Errorf("%s is only removed in de-Google mode: add -mode degoogle", p)
		case e.Level == known.LevelUpdates && !opt.NoUpdates:
			return nil, fmt.Errorf("%s installs security fixes too. To turn it off anyway: add -no-updates", p)
		}
	}

	plan := &Plan{Mode: opt.Mode}
	protected := map[string]bool{}
	for _, a := range known.Protected() {
		if st.Installed[a.Package] && !st.Disabled[a.Package] {
			plan.Protected = append(plan.Protected, a)
			protected[a.Package] = true
		}
	}
	for _, p := range opt.Protect {
		if !ValidPackage(p) {
			return nil, fmt.Errorf("%q is not a package name", p)
		}
		if st.Installed[p] && !protected[p] {
			plan.Protected = append(plan.Protected, known.App{Package: p, Name: p})
			protected[p] = true
		}
	}

	var candidates []known.Entry
	for _, e := range known.Entries() {
		if e.Level == known.LevelNone || e.Level == known.LevelBuiltin || !st.Installed[e.Package] {
			continue
		}
		if e.Level == known.LevelUpdates && !opt.NoUpdates {
			continue
		}
		if st.Disabled[e.Package] {
			plan.AlreadyOff++
			continue
		}
		if !e.Fits(st.Maker) {
			plan.skip(e.Package, "owners of this make lost something they need without it")
			continue
		}
		step := Step{Package: e.Package, Category: e.Category, Level: e.Level, Note: e.Note, Breaks: e.Breaks, Reports: e.Reports}
		switch {
		case e.Level == known.LevelDegoogle && opt.Mode != Degoogle:
			continue
		case e.Level == known.LevelOptional && !also[e.Package] && !(opt.Thorough && !keep[e.Package]):
			plan.Optional = append(plan.Optional, step)
			continue
		case keep[e.Package]:
			plan.skip(e.Package, "kept at your request")
			continue
		case protected[e.Package]:
			plan.skip(e.Package, "it is on the list of apps that must keep working")
			continue
		case IsCritical(e.Package):
			plan.skip(e.Package, "the TV needs it")
			continue
		case st.homeIsWired(e.Package):
			plan.skip(e.Package, "on Android 14 and newer some TVs crash without it. It stays on")
			continue
		case e.Package == st.IME:
			plan.skip(e.Package, "it is the keyboard in use")
			continue
		}
		candidates = append(candidates, e)
	}

	// A home screen is only turned off if a real one is left afterwards.
	going := map[string]bool{}
	for _, e := range candidates {
		going[e.Package] = true
	}
	homeLeft, onlyOurs := false, true
	for _, h := range st.Homes {
		if !going[h] {
			homeLeft = true
			onlyOurs = onlyOurs && h == ourHome
		}
	}

	for _, e := range candidates {
		switch e.Requires {
		case "home":
			if !homeLeft {
				plan.skip(e.Package, "no other home screen is installed. Install tv-freedom first")
				continue
			}
			// With only tv-freedom left, uninstalling it would leave a black
			// screen, unless the app can always bring this one back.
			if onlyOurs && !st.AppReturns && st.AppAsks {
				plan.skip(e.Package, "it stays on. This TV asks again after every restart whether tv-freedom is allowed. Tick Always allow when it does")
				continue
			}
			if onlyOurs && !st.AppReturns {
				plan.skip(e.Package, "it can go after the next restart of this TV. Open tv-freedom once after it: the TV first has to let the app back in without asking")
				continue
			}
		case "assistant":
			a := st.Assistant
			if a == "" || a == e.Package || !st.Installed[a] || st.Disabled[a] {
				plan.skip(e.Package, "no other assistant is set, so the mic button would do nothing")
				continue
			}
		case "youtube":
			if !anyUsable(st, known.Replacements("youtube")) {
				plan.skip(e.Package, "no other YouTube app is installed")
				continue
			}
		case "screensaver":
			d := st.Screensaver
			if d == "" || d == e.Package || !st.Installed[d] || st.Disabled[d] {
				plan.skip(e.Package, "no other screensaver is set, so the TV would be left without one")
				continue
			}
		case "":
		default:
			// A condition this version does not know is a guard it cannot
			// check, so the package stays on.
			plan.skip(e.Package, "its catalog entry asks for a check this version of tvf does not know")
			continue
		}
		plan.Steps = append(plan.Steps, Step{Package: e.Package, Category: e.Category, Level: e.Level, Note: e.Note, Breaks: e.Breaks, Reports: e.Reports})
	}
	sort.SliceStable(plan.Steps, func(i, j int) bool { return rank(plan.Steps[i]) < rank(plan.Steps[j]) })
	return plan, nil
}

func (p *Plan) skip(pkg, reason string) {
	p.Skipped = append(p.Skipped, Skip{Package: pkg, Reason: reason})
}

// rank puts the Google plumbing last, so the riskiest changes happen after
// everything else has already been verified.
func rank(s Step) int {
	if s.Level == known.LevelDegoogle {
		return 1
	}
	return 0
}

func anyUsable(st *State, pkgs []string) bool {
	for _, p := range pkgs {
		if st.Installed[p] && !st.Disabled[p] {
			return true
		}
	}
	return false
}

func set(list []string) map[string]bool {
	m := map[string]bool{}
	for _, s := range list {
		if s = strings.TrimSpace(s); s != "" {
			m[s] = true
		}
	}
	return m
}

// Text prints the plan for a person.
func (p *Plan) Text(w io.Writer) {
	if len(p.Steps) == 0 {
		fmt.Fprintln(w, "Nothing to turn off.")
	} else {
		fmt.Fprintf(w, "Will turn off %d package(s) (%s mode):\n", len(p.Steps), p.Mode)
		for _, s := range p.Steps {
			fmt.Fprintf(w, "  %-10s %s\n             %s%s\n", s.Category, s.Package, s.Note, s.evidence())
			if s.Breaks != "" {
				fmt.Fprintf(w, "             What stops: %s\n", s.Breaks)
			}
		}
	}
	if p.AlreadyOff > 0 {
		fmt.Fprintf(w, "\nAlready off: %d\n", p.AlreadyOff)
	}
	if len(p.Skipped) > 0 {
		fmt.Fprintln(w, "\nLeft alone:")
		for _, s := range p.Skipped {
			fmt.Fprintf(w, "  %s\n             %s\n", s.Package, s.Reason)
		}
	}
	if len(p.Optional) > 0 {
		fmt.Fprintln(w, "\nOptional (name them with -also, or take them all with -thorough):")
		for _, s := range p.Optional {
			fmt.Fprintf(w, "  %s\n             %s%s\n", s.Package, s.Note, s.evidence())
		}
	}
	if len(p.Protected) > 0 {
		var names []string
		for _, a := range p.Protected {
			names = append(names, a.Name)
		}
		fmt.Fprintf(w, "\nMust keep working: %s\n", strings.Join(names, ", "))
		if p.Mode == Standard {
			fmt.Fprintln(w, "  Standard mode does not touch Play Services, the Google Services Framework or the Play Store.")
		} else {
			fmt.Fprintln(w, "  Each is opened after the change. If one fails to open, everything is turned back on.")
		}
	}
}
