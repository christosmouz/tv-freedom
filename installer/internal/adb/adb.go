// Package adb is a thin wrapper around the adb binary.
package adb

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"time"
)

// Device is one entry from `adb devices -l`.
type Device struct {
	Serial string
	State  string // device, unauthorized, offline
	Model  string
}

// Client runs commands against one device.
type Client struct {
	Bin    string
	Serial string
	// Timeout per command. Some dumpsys calls on TVs take a while.
	Timeout time.Duration
}

// Find locates an adb binary: next to our own executable first (bundled
// releases ship it there), then PATH, then the usual SDK locations.
func Find() (string, error) {
	name := "adb"
	if runtime.GOOS == "windows" {
		name = "adb.exe"
	}
	if exe, err := os.Executable(); err == nil {
		p := filepath.Join(filepath.Dir(exe), "platform-tools", name)
		if fileExists(p) {
			return p, nil
		}
	}
	if p, err := exec.LookPath(name); err == nil {
		return p, nil
	}
	var candidates []string
	for _, env := range []string{"ANDROID_HOME", "ANDROID_SDK_ROOT"} {
		if v := os.Getenv(env); v != "" {
			candidates = append(candidates, filepath.Join(v, "platform-tools", name))
		}
	}
	if home, err := os.UserHomeDir(); err == nil {
		candidates = append(candidates,
			filepath.Join(home, "Library", "Android", "sdk", "platform-tools", name),
			filepath.Join(home, "Android", "Sdk", "platform-tools", name),
			filepath.Join(home, "AppData", "Local", "Android", "Sdk", "platform-tools", name),
		)
	}
	for _, p := range candidates {
		if fileExists(p) {
			return p, nil
		}
	}
	return "", errors.New("adb not found: install Android platform-tools or put adb on PATH")
}

// Devices lists attached devices.
func Devices(bin string) ([]Device, error) {
	out, err := run(context.Background(), bin, "devices", "-l")
	if err != nil {
		return nil, err
	}
	return parseDevices(out), nil
}

func parseDevices(out string) []Device {
	var devs []Device
	for _, line := range strings.Split(out, "\n") {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "List of devices") || strings.HasPrefix(line, "*") {
			continue
		}
		f := strings.Fields(line)
		if len(f) < 2 {
			continue
		}
		d := Device{Serial: f[0], State: f[1]}
		for _, kv := range f[2:] {
			if v, ok := strings.CutPrefix(kv, "model:"); ok {
				d.Model = v
			}
		}
		devs = append(devs, d)
	}
	return devs
}

// Connect runs `adb connect host:port`.
func Connect(bin, addr string) error {
	if !strings.Contains(addr, ":") {
		addr += ":5555"
	}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	out, err := run(ctx, bin, "connect", addr)
	if err != nil {
		return err
	}
	if strings.Contains(out, "failed") || strings.Contains(out, "unable") {
		return fmt.Errorf("adb connect %s: %s", addr, strings.TrimSpace(out))
	}
	return nil
}

// Shell runs a shell command on the device and returns stdout.
func (c *Client) Shell(cmd string) (string, error) {
	t := c.Timeout
	if t == 0 {
		t = 90 * time.Second
	}
	ctx, cancel := context.WithTimeout(context.Background(), t)
	defer cancel()
	return run(ctx, c.Bin, "-s", c.Serial, "shell", cmd)
}

func run(ctx context.Context, bin string, args ...string) (string, error) {
	cmd := exec.CommandContext(ctx, bin, args...)
	var stdout, stderr bytes.Buffer
	cmd.Stdout = &stdout
	cmd.Stderr = &stderr
	if err := cmd.Run(); err != nil {
		if ctx.Err() == context.DeadlineExceeded {
			return stdout.String(), fmt.Errorf("adb %s: timed out", strings.Join(args, " "))
		}
		msg := strings.TrimSpace(stderr.String())
		if msg == "" {
			msg = err.Error()
		}
		return stdout.String(), fmt.Errorf("adb %s: %s", strings.Join(args, " "), msg)
	}
	return stdout.String(), nil
}

func fileExists(p string) bool {
	st, err := os.Stat(p)
	return err == nil && !st.IsDir()
}
