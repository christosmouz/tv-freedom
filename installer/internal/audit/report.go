package audit

import (
	"fmt"
	"io"
	"strings"
)

// Text writes a human-readable report.
func (r *Report) Text(w io.Writer) {
	d := r.Device
	name := strings.TrimSpace(d.Manufacturer + " " + d.Model)
	if d.Board != "" {
		name += " (" + d.Board + ")"
	}
	fmt.Fprintf(w, "tvf audit · %s · Android %s\n", name, d.Android)
	var sec []string
	if d.Bootloader == "1" {
		sec = append(sec, "bootloader locked")
	} else if d.Bootloader == "0" {
		sec = append(sec, "bootloader UNLOCKED")
	}
	if d.VerifiedBoot != "" {
		sec = append(sec, "verified boot "+d.VerifiedBoot)
	}
	if d.BuildType != "" {
		sec = append(sec, d.BuildType+" build")
	}
	if len(sec) > 0 {
		fmt.Fprintln(w, strings.Join(sec, " · "))
	}
	fmt.Fprintf(w, "%d packages (%d system, %d disabled)\n", r.Counts.Packages, r.Counts.System, r.Counts.Disabled)

	head(w, "WHO SENDS DATA")
	if r.Window != nil {
		fmt.Fprintf(w, "  Since %s (from the TV's own traffic counters)\n", r.Window.From.Format("2006-01-02 15:04"))
	}
	if r.TotalTx > 0 || r.TotalRx > 0 {
		fmt.Fprintf(w, "  Whole TV: %s up, %s down\n", human(r.TotalTx), human(r.TotalRx))
	}
	if len(r.Uploaders) == 0 {
		fmt.Fprintln(w, "  No per-app breakdown available.")
	}
	for i, u := range r.Uploaders {
		if i == 15 {
			fmt.Fprintf(w, "  ... %d more in the JSON report\n", len(r.Uploaders)-15)
			break
		}
		flags := ""
		if len(u.Flags) > 0 {
			flags = "  [" + strings.Join(u.Flags, ", ") + "]"
		}
		fmt.Fprintf(w, "  %2d. %-52s %10s up %10s down%s\n", i+1, trunc(u.Label, 52), human(u.Tx), human(u.Rx), flags)
	}

	head(w, "MICROPHONE AND CAMERA")
	if r.unread("package_dump") {
		fmt.Fprintln(w, "  Which apps hold the microphone or camera permission could not be read from this TV.")
	} else {
		fmt.Fprintf(w, "  Microphone permission: %d apps. Camera permission: %d apps.\n", len(r.MicHolders), len(r.CamHolders))
	}
	if r.unread("appops") {
		fmt.Fprintln(w, "  The TV's history of microphone and camera use could not be read, so this says nothing about use.")
	} else if len(r.OpUses) == 0 {
		fmt.Fprintln(w, "  No recorded microphone or camera use in the TV's history.")
	} else {
		fmt.Fprintln(w, "  Recorded use (most recent first):")
		for _, u := range r.OpUses {
			op := "mic"
			if u.Op == "CAMERA" {
				op = "camera"
			}
			dur := ""
			if u.LastDur != "" {
				dur = ", last for " + u.LastDur
			}
			fmt.Fprintf(w, "    %-6s %-48s last %s (%d entries%s)\n", op, trunc(u.Package, 48), u.LastAccess, u.Accesses, dur)
		}
	}

	active := 0
	for _, f := range r.Flagged {
		if !f.Disabled {
			active++
		}
	}
	head(w, fmt.Sprintf("FLAGGED PACKAGES (%d active, %d already disabled)", active, len(r.Flagged)-active))
	if len(r.Flagged) == 0 {
		fmt.Fprintln(w, "  None.")
	}
	for _, f := range r.Flagged {
		state := ""
		if f.Disabled {
			state = " (disabled)"
		}
		basis := ""
		if !f.Known {
			basis = " [name match, unverified]"
		}
		fmt.Fprintf(w, "  %-10s %s%s\n             %s%s\n", strings.ToUpper(string(f.Category)), f.Package, state, f.Note, basis)
	}

	head(w, "WHO SITS WHERE")
	row := func(k, v string) {
		if v == "" {
			v = "(none)"
		}
		fmt.Fprintf(w, "  %-15s %s\n", k, v)
	}
	row("Home screen", r.Roles.Home)
	row("Assistant", r.Roles.Assistant)
	row("Voice service", r.Roles.VoiceService)
	row("Keyboard", r.Roles.Keyboard)
	row("Accessibility", strings.Join(r.Roles.Accessibility, ", "))

	if len(r.Exposure) > 0 {
		head(w, "EXPOSURE")
		for _, e := range r.Exposure {
			fmt.Fprintf(w, "  ! %s\n", e)
		}
	}
	if len(r.Errors) > 0 {
		head(w, "COULD NOT READ")
		for _, e := range r.Errors {
			fmt.Fprintf(w, "  - %s\n", e)
		}
	}
	fmt.Fprintln(w)
}

func head(w io.Writer, s string) {
	fmt.Fprintf(w, "\n%s\n", s)
}

func trunc(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n-1] + "…"
}

func human(b int64) string {
	const unit = 1000
	if b < unit {
		return fmt.Sprintf("%d B", b)
	}
	div, exp := int64(unit), 0
	for n := b / unit; n >= unit; n /= unit {
		div *= unit
		exp++
	}
	return fmt.Sprintf("%.1f %cB", float64(b)/float64(div), "kMGTPE"[exp])
}
