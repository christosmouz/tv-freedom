package lockdown

import (
	"errors"
	"os"
	"os/exec"
	"strings"
	"testing"
)

// fakeTV keeps settings, app-ops, permissions and listeners the way the
// commands this package uses see them.
type fakeTV struct {
	settings map[string]string
	state    map[string]string
	file     string
	refuse   string
}

func (tv *fakeTV) Shell(cmd string) (string, error) {
	if tv.refuse != "" && strings.Contains(cmd, tv.refuse) && !strings.HasPrefix(cmd, "printf") {
		return "Security exception: no\nmore", errors.New("exit status 255")
	}
	f := strings.Fields(cmd)
	unquote := func(s string) string { return strings.Trim(s, "'") }
	switch {
	case strings.HasPrefix(cmd, "cat "):
		return tv.file, nil
	case strings.HasPrefix(cmd, "rm -f "):
		tv.file = ""
	case strings.HasPrefix(cmd, "printf "):
		out, err := exec.Command("sh", "-c", strings.TrimSuffix(cmd, " > "+File)).Output()
		tv.file = string(out)
		return "", err
	case strings.HasPrefix(cmd, "settings get "):
		if v, ok := tv.settings[f[2]+" "+f[3]]; ok {
			return v + "\n", nil
		}
		return "null\n", nil
	case strings.HasPrefix(cmd, "settings put "):
		tv.settings[f[2]+" "+f[3]] = unquote(f[4])
	case strings.HasPrefix(cmd, "settings delete "):
		delete(tv.settings, f[2]+" "+f[3])
	case strings.HasPrefix(cmd, "appops set "):
		tv.state[f[2]+" "+f[3]] = f[4]
	case strings.HasPrefix(cmd, "pm grant "):
		tv.state[f[2]+" "+f[3]] = "granted"
	case strings.HasPrefix(cmd, "cmd notification allow_listener "):
		tv.state[unquote(f[3])] = "allowed"
	default:
		return "", errors.New("unexpected command: " + cmd)
	}
	return "", nil
}

func locked() *fakeTV {
	tv := &fakeTV{
		settings: map[string]string{
			"global ota_disable_automatic_update":   "1",
			"global private_dns_mode":               "hostname",
			"global private_dns_specifier":          "dns.adguard-dns.com",
			"secure enabled_accessibility_services": "com.a/.One",
		},
		state: map[string]string{
			"com.x REQUEST_INSTALL_PACKAGES":        "deny",
			"com.x android.permission.RECORD_AUDIO": "revoked",
		},
	}
	for _, c := range []Change{
		{"updates.google", Setting, "global", "ota_disable_automatic_update", Unset, "1"},
		{"dns", Setting, "global", "private_dns_specifier", Unset, "dns.adguard-dns.com"},
		{"dns", Setting, "global", "private_dns_mode", "opportunistic", "hostname"},
		{"access:com.c", List, "secure", "enabled_accessibility_services", "com.a/.One:com.b/.Two:com.c/.Three", "com.a/.One:com.b/.Two"},
		{"access:com.b", List, "secure", "enabled_accessibility_services", "com.a/.One:com.b/.Two", "com.a/.One"},
		{"install:com.x", Op, "com.x", "REQUEST_INSTALL_PACKAGES", "default", "deny"},
		{"mic:com.x", Permission, "com.x", "android.permission.RECORD_AUDIO", "granted", "revoked"},
	} {
		tv.file += c.String() + "\n"
	}
	return tv
}

func TestCasesSharedWithTheApp(t *testing.T) {
	b, err := os.ReadFile("testdata/cases.txt")
	if err != nil {
		t.Fatal(err)
	}
	lines := strings.Split(strings.TrimSpace(string(b)), "\n")[1:]
	if len(lines)%3 != 0 || len(lines) == 0 {
		t.Fatalf("%d lines", len(lines))
	}
	for i := 0; i < len(lines); i += 3 {
		c, err := Parse(lines[i])
		if err != nil || len(c) != 1 {
			t.Errorf("%q: %v", lines[i], err)
			continue
		}
		if got := c[0].String(); got != lines[i] {
			t.Errorf("written back as %q, want %q", got, lines[i])
		}
		now, want := strings.TrimPrefix(lines[i+1], "-"), strings.TrimPrefix(lines[i+2], "-")
		if got := c[0].Undo(now); got != want {
			t.Errorf("%q now %q\n got %q\nwant %q", lines[i], now, got, want)
		}
	}
}

func TestUndoAllIsExact(t *testing.T) {
	tv := locked()
	done, err := Undo(tv)
	if err != nil || len(done) != 7 {
		t.Fatalf("done %d, err %v", len(done), err)
	}
	if len(tv.settings) != 2 ||
		tv.settings["global private_dns_mode"] != "opportunistic" ||
		tv.settings["secure enabled_accessibility_services"] != "com.a/.One:com.b/.Two:com.c/.Three" {
		t.Errorf("settings are %v", tv.settings)
	}
	if tv.state["com.x REQUEST_INSTALL_PACKAGES"] != "default" || tv.state["com.x android.permission.RECORD_AUDIO"] != "granted" {
		t.Errorf("rights are %v", tv.state)
	}
	if tv.file != "" {
		t.Errorf("record still holds %q", tv.file)
	}
	if done, err := Undo(tv); err != nil || len(done) != 0 {
		t.Errorf("a second undo did %v, %v", done, err)
	}
}

func TestUndoOneLeavesTheRest(t *testing.T) {
	tv := locked()
	done, err := Undo(tv, "dns")
	if err != nil || len(done) != 2 {
		t.Fatalf("done %v, err %v", done, err)
	}
	if _, set := tv.settings["global private_dns_specifier"]; set || tv.settings["global ota_disable_automatic_update"] != "1" {
		t.Errorf("settings are %v", tv.settings)
	}
	left, err := Load(tv)
	if err != nil || len(left) != 5 || left[0].Item != "updates.google" || left[4].Item != "mic:com.x" {
		t.Errorf("record is %v, %v", left, err)
	}
}

func TestRefusedUndoStaysOnRecord(t *testing.T) {
	tv := locked()
	tv.refuse = "pm grant"
	done, err := Undo(tv)
	if err == nil || len(done) != 6 {
		t.Fatalf("done %d, err %v", len(done), err)
	}
	left, _ := Load(tv)
	if len(left) != 1 || left[0].Kind != Permission {
		t.Errorf("record is %v", left)
	}
}

func TestDamagedRecordChangesNothing(t *testing.T) {
	for _, bad := range []string{
		"something else",
		"1\tx\tsetting\tglobal\tname; reboot\t0\t1",
		"1\tx\tpermission\tcom.a;id\tandroid.permission.CAMERA\tgranted\trevoked",
		"1\tx\top\tcom.a\tGET_USAGE_STATS\tallow; id\tdeny",
		"1\tx\tlistener\tcom.a\tcom.a/'x\tallowed\toff",
		"1\tx\treboot\tglobal\tname\t0\t1",
		"2\tx\tsetting\tglobal\tname\t0\t1",
	} {
		tv := locked()
		tv.file += bad + "\n"
		if _, err := Undo(tv); err == nil {
			t.Errorf("%q was accepted", bad)
		}
		if tv.settings["global ota_disable_automatic_update"] != "1" {
			t.Errorf("%q: something was changed", bad)
		}
	}
}
