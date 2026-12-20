package audit

import (
	"strings"
	"testing"
)

func TestParseGetprop(t *testing.T) {
	p := ParseGetprop("[ro.product.model]: [Smart TV]\n[ro.build.version.sdk]: [31]\n[empty]: []\ngarbage\n")
	if p["ro.product.model"] != "Smart TV" || p["ro.build.version.sdk"] != "31" {
		t.Fatalf("got %v", p)
	}
	if v, ok := p["empty"]; !ok || v != "" {
		t.Fatalf("empty value: %q %v", v, ok)
	}
}

func TestParsePackages(t *testing.T) {
	out := `package:/system/app/Foo/Foo.apk=com.example.foo uid:1000
package:/data/app/~~aB3d==/com.example.bar-Xy9z==/base.apk=com.example.bar uid:10123
package:/system/priv-app/Shared/Shared.apk=com.example.shared uid:1000,1001
`
	pkgs := ParsePackages(out)
	if len(pkgs) != 3 {
		t.Fatalf("want 3, got %d: %+v", len(pkgs), pkgs)
	}
	if pkgs[1].Name != "com.example.bar" || pkgs[1].UID != 10123 || pkgs[1].Path != "/data/app/~~aB3d==/com.example.bar-Xy9z==/base.apk" {
		t.Fatalf("base64 path: %+v", pkgs[1])
	}
	if pkgs[2].UID != 1000 {
		t.Fatalf("multi uid: %+v", pkgs[2])
	}
}

func TestParseNetstats(t *testing.T) {
	out := `Active interfaces:
  iface=wlan0 ident=[{type=WIFI}]
Dev stats:
  Pending bytes: 0
  ident=[{type=WIFI}] uid=-1 set=ALL tag=0x0
    NetworkStatsHistory: bucketDuration=3600
      st=1700000000 rb=999 rp=1 tb=999 tp=1 op=0
UID stats:
  Pending bytes: 0
  ident=[{type=WIFI, metered=false}] uid=1000 set=DEFAULT tag=0x0
    NetworkStatsHistory: bucketDuration=7200
      st=1700000000 rb=100 rp=1 tb=1000 tp=1 op=0
      st=1700007200 rb=200 rp=1 tb=2000 tp=1 op=0
  ident=[{type=WIFI, metered=false}] uid=1000 set=FOREGROUND tag=0x0
    NetworkStatsHistory: bucketDuration=7200
      st=1700014400 rb=50 rp=1 tb=500 tp=1 op=0
  ident=[{type=ETHERNET}] uid=10050 set=DEFAULT tag=0x0
    NetworkStatsHistory: bucketDuration=7200
      st=1700000000 rb=7 rp=1 tb=3 tp=1 op=0
UID tag stats:
  ident=[{type=WIFI}] uid=1000 set=DEFAULT tag=0xffffff01
    NetworkStatsHistory: bucketDuration=7200
      st=1700000000 rb=123456 rp=1 tb=123456 tp=1 op=0
`
	res := ParseNetstats(out)
	sys := res.ByUID[1000]
	if sys == nil || sys.Tx != 3500 || sys.Rx != 350 {
		t.Fatalf("uid 1000: %+v", sys)
	}
	if app := res.ByUID[10050]; app == nil || app.Tx != 3 || app.Rx != 7 {
		t.Fatalf("uid 10050: %+v", app)
	}
	if _, ok := res.ByUID[-1]; ok {
		t.Fatal("dev stats leaked into uid stats")
	}
	if res.From.Unix() != 1700000000 || res.To.Unix() != 1700014400 {
		t.Fatalf("window %v %v", res.From, res.To)
	}
}

func TestParseAppOps(t *testing.T) {
	out := `Current AppOps Service state:
  Uid 10045:
    state=cch
    Package com.example.voice:
      RECORD_AUDIO (allow):
        Access: [fg-s] 2026-02-24 09:00:00.000 (-1d1h0m0s0ms) duration=+2s
        Access: [top-s] 2026-02-25 10:14:02.123 (-0d0h5m0s0ms) duration=+3s123ms
      CAMERA (ignore):
      WAKE_LOCK (allow):
        Access: [fg-s] 2026-02-25 11:00:00.000 (-0d0h1m0s0ms)
  Uid 10046:
    Package com.example.quiet:
      RECORD_AUDIO (default):
`
	uses := ParseAppOps(out, map[string]bool{"RECORD_AUDIO": true, "CAMERA": true})
	if len(uses) != 3 {
		t.Fatalf("want 3 op entries, got %d: %+v", len(uses), uses)
	}
	v := uses[0]
	if v.Package != "com.example.voice" || v.Op != "RECORD_AUDIO" || v.Accesses != 2 ||
		v.LastAccess != "2026-02-25 10:14:02" || v.LastDur != "3s123ms" || v.Mode != "allow" {
		t.Fatalf("voice: %+v", v)
	}
	for _, u := range uses {
		if u.Op == "WAKE_LOCK" {
			t.Fatal("unrequested op included")
		}
	}
}

func TestParseGrantedPermission(t *testing.T) {
	out := `Packages:
  Package [com.example.a] (abc123):
    install permissions:
      android.permission.RECORD_AUDIO: granted=true
  Package [com.example.b] (def456):
    runtime permissions:
      android.permission.RECORD_AUDIO: granted=false, flags=[ USER_SET ]
  Package [com.example.c] (ghi789):
    runtime permissions:
      android.permission.RECORD_AUDIO: granted=true, flags=[ GRANTED_BY_DEFAULT ]
      android.permission.CAMERA: granted=true
`
	mic := ParseGrantedPermission(out, "android.permission.RECORD_AUDIO")
	if len(mic) != 2 || mic[0] != "com.example.a" || mic[1] != "com.example.c" {
		t.Fatalf("mic: %v", mic)
	}
	if cam := ParseGrantedPermission(out, "android.permission.CAMERA"); len(cam) != 1 {
		t.Fatalf("cam: %v", cam)
	}
}

func TestParseResolvedActivityAndComponents(t *testing.T) {
	out := "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\ncom.google.android.apps.tv.launcherx/.home.HomeActivity\n"
	if got := ParseResolvedActivity(out); got != "com.google.android.apps.tv.launcherx/.home.HomeActivity" {
		t.Fatalf("home: %q", got)
	}
	got := SplitComponentList("com.a/.Svc:com.b/com.b.Other")
	if len(got) != 2 || got[0] != "com.a" || got[1] != "com.b" {
		t.Fatalf("components: %v", got)
	}
	if SplitComponentList("null") != nil {
		t.Fatal("null should be empty")
	}
}

func TestSharedUserGrantsAreNotThePreviousPackages(t *testing.T) {
	out := `Packages:
  Package [com.example.quiet] (1a2b3c):
    runtime permissions:
      android.permission.INTERNET: granted=true
Shared users:
  SharedUser [android.uid.system] (4d5e6f):
    install permissions:
      android.permission.RECORD_AUDIO: granted=true
`
	if got := ParseGrantedPermission(out, "android.permission.RECORD_AUDIO"); len(got) != 0 {
		t.Fatalf("a shared user's microphone grant was pinned on %v", got)
	}
}

func TestAnUnreadHistoryIsNotReportedAsNoUse(t *testing.T) {
	var b strings.Builder
	(&Report{Unread: []string{"appops", "package_dump"}}).Text(&b)
	if strings.Contains(b.String(), "No recorded microphone or camera use") || strings.Contains(b.String(), "Microphone permission: 0 apps") {
		t.Fatalf("a failed read was reported as a clean result:\n%s", b.String())
	}
}
