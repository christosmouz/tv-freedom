package audit

import (
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"
)

// ParseGetprop parses `getprop` output: lines of `[key]: [value]`.
func ParseGetprop(out string) map[string]string {
	props := map[string]string{}
	for _, line := range strings.Split(out, "\n") {
		line = strings.TrimSpace(line)
		if !strings.HasPrefix(line, "[") {
			continue
		}
		k, v, ok := strings.Cut(line, "]: [")
		if !ok {
			continue
		}
		props[strings.TrimPrefix(k, "[")] = strings.TrimSuffix(v, "]")
	}
	return props
}

// Package is one installed package.
type Package struct {
	Name     string `json:"name"`
	Path     string `json:"path,omitempty"`
	UID      int    `json:"uid"`
	System   bool   `json:"system"`
	Disabled bool   `json:"disabled"`
}

// ParsePackages parses `pm list packages -f -U`.
// Lines look like: package:/data/app/~~ab==/com.foo-x==/base.apk=com.foo uid:10123
// The path can contain '=' (base64 dir names), so the package name is
// everything after the last '='.
func ParsePackages(out string) []Package {
	var pkgs []Package
	for _, line := range strings.Split(out, "\n") {
		line = strings.TrimSpace(line)
		rest, ok := strings.CutPrefix(line, "package:")
		if !ok {
			continue
		}
		uid := -1
		if i := strings.LastIndex(rest, " uid:"); i >= 0 {
			uidStr := rest[i+len(" uid:"):]
			if j := strings.IndexAny(uidStr, ", "); j >= 0 {
				uidStr = uidStr[:j]
			}
			if n, err := strconv.Atoi(uidStr); err == nil {
				uid = n
			}
			rest = rest[:i]
		}
		p := Package{UID: uid}
		if i := strings.LastIndex(rest, "="); i >= 0 {
			p.Path, p.Name = rest[:i], rest[i+1:]
		} else {
			p.Name = rest
		}
		if p.Name != "" {
			pkgs = append(pkgs, p)
		}
	}
	return pkgs
}

// ParsePackageNames parses plain `pm list packages` output into a set.
func ParsePackageNames(out string) map[string]bool {
	set := map[string]bool{}
	for _, line := range strings.Split(out, "\n") {
		if name, ok := strings.CutPrefix(strings.TrimSpace(line), "package:"); ok && name != "" {
			set[name] = true
		}
	}
	return set
}

// Traffic is bytes moved by one UID over the netstats history window.
type Traffic struct {
	UID int   `json:"uid"`
	Rx  int64 `json:"rx_bytes"`
	Tx  int64 `json:"tx_bytes"`
}

// NetstatsResult is the parsed per-UID traffic plus the window it covers.
type NetstatsResult struct {
	ByUID map[int]*Traffic
	// Device totals from "Dev stats" (all interfaces, all apps).
	DevRx, DevTx int64
	From         time.Time
	To           time.Time
}

var (
	reUID    = regexp.MustCompile(`\buid=(-?\d+)`)
	reTag    = regexp.MustCompile(`\btag=(0x[0-9a-fA-F]+)`)
	reBucket = regexp.MustCompile(`\bst=(\d+)`)
	reRB     = regexp.MustCompile(`\brb=(\d+)`)
	reTB     = regexp.MustCompile(`\btb=(\d+)`)
)

// ParseNetstats parses `dumpsys netstats detail`, summing the "UID stats"
// section (tag 0x0 = totals) across all buckets and network identities.
func ParseNetstats(out string) NetstatsResult {
	res := NetstatsResult{ByUID: map[int]*Traffic{}}
	inUID, inDev := false, false
	cur := (*Traffic)(nil)
	dev := &Traffic{UID: -1}
	var minSt, maxSt, devMin, devMax int64
	for _, raw := range strings.Split(out, "\n") {
		line := strings.TrimSpace(raw)
		switch {
		case strings.HasPrefix(line, "UID stats:"):
			inUID, inDev, cur = true, false, nil
			continue
		case strings.HasPrefix(line, "Dev stats:"):
			inUID, inDev, cur = false, true, dev
			continue
		case strings.HasSuffix(line, "stats:"):
			// "UID tag stats:", "Xt stats:" etc.
			inUID, inDev, cur = false, false, nil
			continue
		}
		if inDev {
			if strings.HasPrefix(line, "st=") {
				if m := reBucket.FindStringSubmatch(line); m != nil {
					st, _ := strconv.ParseInt(m[1], 10, 64)
					if devMin == 0 || st < devMin {
						devMin = st
					}
					if st > devMax {
						devMax = st
					}
				}
				if m := reRB.FindStringSubmatch(line); m != nil {
					n, _ := strconv.ParseInt(m[1], 10, 64)
					dev.Rx += n
				}
				if m := reTB.FindStringSubmatch(line); m != nil {
					n, _ := strconv.ParseInt(m[1], 10, 64)
					dev.Tx += n
				}
			}
			continue
		}
		if !inUID {
			continue
		}
		if m := reUID.FindStringSubmatch(line); m != nil && strings.Contains(line, "ident=") {
			cur = nil
			if t := reTag.FindStringSubmatch(line); t != nil && t[1] != "0x0" {
				continue
			}
			uid, _ := strconv.Atoi(m[1])
			tr := res.ByUID[uid]
			if tr == nil {
				tr = &Traffic{UID: uid}
				res.ByUID[uid] = tr
			}
			cur = tr
			continue
		}
		if cur == nil || !strings.HasPrefix(line, "st=") {
			continue
		}
		if m := reBucket.FindStringSubmatch(line); m != nil {
			st, _ := strconv.ParseInt(m[1], 10, 64)
			if minSt == 0 || st < minSt {
				minSt = st
			}
			if st > maxSt {
				maxSt = st
			}
		}
		if m := reRB.FindStringSubmatch(line); m != nil {
			n, _ := strconv.ParseInt(m[1], 10, 64)
			cur.Rx += n
		}
		if m := reTB.FindStringSubmatch(line); m != nil {
			n, _ := strconv.ParseInt(m[1], 10, 64)
			cur.Tx += n
		}
	}
	res.DevRx, res.DevTx = dev.Rx, dev.Tx
	if minSt == 0 {
		minSt, maxSt = devMin, devMax
	}
	if minSt > 0 {
		res.From = time.Unix(minSt, 0)
		res.To = time.Unix(maxSt, 0)
	}
	return res
}

// OpUse is one app op (mic, camera) as seen for one package.
type OpUse struct {
	Package    string `json:"package"`
	Op         string `json:"op"`
	Mode       string `json:"mode,omitempty"`
	LastAccess string `json:"last_access,omitempty"` // device-local timestamp as printed
	Accesses   int    `json:"access_entries"`
	LastDur    string `json:"last_duration,omitempty"`
}

var (
	reOpLine   = regexp.MustCompile(`^([A-Z_]+) \(([a-z_]+)`)
	reAccessTS = regexp.MustCompile(`(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})`)
	reDuration = regexp.MustCompile(`duration=\+?([0-9a-z]+)`)
)

// ParseAppOps parses `dumpsys appops` and returns uses of the given ops.
// Format (Android 11+):
//
//	Package com.foo:
//	  RECORD_AUDIO (allow):
//	    Access: [fg-s] 2026-02-25 10:14:02.123 (-1d2h3m4s5ms) duration=+3s
func ParseAppOps(out string, ops map[string]bool) []OpUse {
	var uses []OpUse
	pkg := ""
	var cur *OpUse
	flush := func() {
		if cur != nil {
			uses = append(uses, *cur)
			cur = nil
		}
	}
	for _, raw := range strings.Split(out, "\n") {
		line := strings.TrimSpace(raw)
		if name, ok := strings.CutPrefix(line, "Package "); ok && strings.HasSuffix(name, ":") {
			flush()
			pkg = strings.TrimSuffix(name, ":")
			continue
		}
		if strings.HasPrefix(line, "Uid ") {
			flush()
			pkg = ""
			continue
		}
		if m := reOpLine.FindStringSubmatch(line); m != nil {
			flush()
			if pkg != "" && ops[m[1]] {
				cur = &OpUse{Package: pkg, Op: m[1], Mode: m[2]}
			}
			continue
		}
		if cur == nil || !strings.HasPrefix(line, "Access:") {
			continue
		}
		cur.Accesses++
		if ts := reAccessTS.FindString(line); ts != "" && ts > cur.LastAccess {
			cur.LastAccess = ts
			if d := reDuration.FindStringSubmatch(line); d != nil {
				cur.LastDur = d[1]
			} else {
				cur.LastDur = ""
			}
		}
	}
	flush()
	sort.Slice(uses, func(i, j int) bool { return uses[i].LastAccess > uses[j].LastAccess })
	return uses
}

// ParseGrantedPermission scans `dumpsys package` for packages holding perm
// with granted=true, in either install or runtime permissions.
func ParseGrantedPermission(out, perm string) []string {
	seen := map[string]bool{}
	var pkgs []string
	pkg := ""
	needle := perm + ": granted=true"
	for _, raw := range strings.Split(out, "\n") {
		line := strings.TrimSpace(raw)
		if strings.HasPrefix(line, "Package [") {
			if i := strings.Index(line, "]"); i > len("Package [") {
				pkg = line[len("Package ["):i]
			}
			continue
		}
		// What follows a shared user is that user's, not the last package's.
		if strings.HasPrefix(line, "SharedUser [") {
			pkg = ""
			continue
		}
		if pkg != "" && strings.HasPrefix(line, needle) && !seen[pkg] {
			seen[pkg] = true
			pkgs = append(pkgs, pkg)
		}
	}
	sort.Strings(pkgs)
	return pkgs
}

// ParseResolvedActivity parses `cmd package resolve-activity --brief` output,
// which ends with a component like com.foo/.Main.
func ParseResolvedActivity(out string) string {
	lines := strings.Split(strings.TrimSpace(out), "\n")
	for i := len(lines) - 1; i >= 0; i-- {
		l := strings.TrimSpace(lines[i])
		if strings.Contains(l, "/") && !strings.Contains(l, " ") {
			return l
		}
	}
	return ""
}

// SplitComponentList splits a settings value like "a/.X:b/.Y" into packages.
func SplitComponentList(v string) []string {
	v = strings.TrimSpace(v)
	if v == "" || v == "null" {
		return nil
	}
	var pkgs []string
	for _, c := range strings.Split(v, ":") {
		if p, _, ok := strings.Cut(c, "/"); ok && p != "" {
			pkgs = append(pkgs, p)
		} else if c != "" {
			pkgs = append(pkgs, c)
		}
	}
	return pkgs
}
