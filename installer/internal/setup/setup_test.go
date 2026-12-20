package setup

import (
	"errors"
	"io"
	"strings"
	"testing"
)

// fakeTV keeps settings the way a TV would and can refuse a command.
type fakeTV struct {
	installed map[string]bool
	state     map[string]string
	refuse    string
	ran       []string
}

func newTV() *fakeTV {
	return &fakeTV{installed: map[string]bool{App: true}, state: map[string]string{}}
}

func (t *fakeTV) Shell(cmd string) (string, error) {
	t.ran = append(t.ran, cmd)
	if t.refuse != "" && strings.Contains(cmd, t.refuse) {
		return "Error: not allowed", errors.New("exit 255")
	}
	f := strings.Fields(cmd)
	switch {
	case strings.HasPrefix(cmd, "pm path "):
		if t.installed[f[2]] {
			return "package:/data/app/" + f[2] + "/base.apk", nil
		}
		return "", errors.New("exit 1")
	case strings.HasPrefix(cmd, "cmd role add-role-holder "):
		t.state["role"] = f[4]
		t.state["assistant"] = f[4] + "/.voice.AssistActivity"
	case strings.HasPrefix(cmd, "appops set "):
		t.state["appop:"+f[2]+":"+f[3]] = f[4]
	case strings.HasPrefix(cmd, "appops get "):
		return f[3] + ": " + t.state["appop:"+f[2]+":"+f[3]], nil
	case strings.HasPrefix(cmd, "settings put secure "):
		t.state[f[3]] = f[4]
	case strings.HasPrefix(cmd, "settings delete secure "):
		delete(t.state, f[3])
	case strings.HasPrefix(cmd, "settings get secure "):
		if v, ok := t.state[f[3]]; ok {
			return v, nil
		}
		return "null", nil
	case strings.HasPrefix(cmd, "cmd package compile "):
		t.state["compiled"] = f[len(f)-1]
		return "Success", nil
	case strings.HasPrefix(cmd, "pm grant "):
		t.state["granted:"+f[2]+":"+f[3]] = "true"
	case strings.HasPrefix(cmd, "dumpsys package "):
		out := "arm64: [status=verify] [reason=install]"
		if t.state["compiled"] == f[2] {
			out = "arm64: [status=speed] [reason=cmdline]"
		}
		for k := range t.state {
			if p := "granted:" + f[2] + ":"; strings.HasPrefix(k, p) {
				out += "\n      " + strings.TrimPrefix(k, p) + ": granted=true"
			}
		}
		return out, nil
	case strings.HasPrefix(cmd, "cmd notification allow_listener "):
		t.state["enabled_notification_listeners"] = f[3]
	}
	return "", nil
}

func TestRunGrantsEverything(t *testing.T) {
	tv := newTV()
	res, err := Run(tv, io.Discard)
	if err != nil {
		t.Fatal(err)
	}
	if len(res) != len(Steps) {
		t.Fatalf("got %d results, want %d", len(res), len(Steps))
	}
	for _, r := range res {
		if !r.OK {
			t.Errorf("%s failed: %s", r.Step.Name, r.Why)
		}
	}
	if tv.state["role"] != App || tv.state["appop:"+App+":ACTIVATE_VPN"] != "allow" || tv.state["screensaver_enabled"] != "1" {
		t.Errorf("settings not applied: %v", tv.state)
	}
}

func TestRunNeedsTheApp(t *testing.T) {
	tv := newTV()
	delete(tv.installed, App)
	if _, err := Run(tv, io.Discard); err == nil {
		t.Fatal("expected an error when the app is missing")
	}
	if len(tv.ran) != 1 {
		t.Errorf("changed the TV without the app installed: %v", tv.ran)
	}
}

func TestOneRefusedGrantDoesNotStopTheRest(t *testing.T) {
	tv := newTV()
	tv.refuse = "allow_listener"
	res, _ := Run(tv, io.Discard)
	failed := 0
	for _, r := range res {
		if !r.OK {
			failed++
		}
	}
	if failed != 1 || !res[len(res)-1].OK {
		t.Errorf("want exactly the refused step to fail and later steps to run, got %+v", res)
	}
}

func TestAlwaysOnVPN(t *testing.T) {
	tv := newTV()
	tv.installed["com.wireguard.android"] = true
	if err := AlwaysOnVPN(tv, "com.wireguard.android"); err != nil {
		t.Fatal(err)
	}
	if tv.state["always_on_vpn_app"] != "com.wireguard.android" || tv.state["always_on_vpn_lockdown"] != "0" {
		t.Errorf("not set: %v", tv.state)
	}
	if err := AlwaysOnVPN(tv, "off"); err != nil {
		t.Fatal(err)
	}
	if _, ok := tv.state["always_on_vpn_app"]; ok {
		t.Error("still set after off")
	}
	if err := AlwaysOnVPN(tv, "com.not.installed"); err == nil {
		t.Error("accepted an app that is not installed")
	}
	if err := AlwaysOnVPN(tv, "x; reboot"); err == nil {
		t.Error("accepted something that is not a package name")
	}
}
