package debloat

import (
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// Entry states.
const (
	StatePending  = "pending"  // about to be turned off; may or may not have happened
	StateDisabled = "disabled" // turned off by tvf
	StateRestored = "restored" // turned back on
	StateFailed   = "failed"   // the TV refused; nothing changed
)

// Entry records one package tvf turned off. Only packages that were on
// before are recorded, so undo never turns on something the owner had
// turned off themselves.
type Entry struct {
	Package string    `json:"package"`
	Mode    Mode      `json:"mode"`
	At      time.Time `json:"at"`
	State   string    `json:"state"`
	Note    string    `json:"note,omitempty"`
}

// Trial is a change waiting for the owner's confirmation.
type Trial struct {
	ID       string    `json:"id"`
	PID      string    `json:"pid"`
	Deadline time.Time `json:"deadline"`
	Packages []string  `json:"packages"`
}

// Journal is the record of everything tvf changed on one TV.
type Journal struct {
	Device  string  `json:"device"`
	Entries []Entry `json:"entries"`
	Trial   *Trial  `json:"trial,omitempty"`

	path string
}

// JournalPath is where the journal for a device lives on this computer.
func JournalPath(serial string) (string, error) {
	dir, err := os.UserConfigDir()
	if err != nil {
		return "", err
	}
	name := strings.Map(func(r rune) rune {
		switch {
		case r >= 'a' && r <= 'z', r >= 'A' && r <= 'Z', r >= '0' && r <= '9', r == '.', r == '-':
			return r
		}
		return '_'
	}, serial)
	return filepath.Join(dir, "tvf", "journal-"+name+".json"), nil
}

// LoadJournal reads the journal at path. A missing file is an empty journal.
func LoadJournal(path, device string) (*Journal, error) {
	j := &Journal{Device: device, path: path}
	b, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		return j, nil
	}
	if err != nil {
		return nil, err
	}
	if err := json.Unmarshal(b, j); err != nil {
		return nil, errors.New("journal " + path + " is damaged: " + err.Error())
	}
	j.path = path
	return j, nil
}

// Save writes the journal atomically.
func (j *Journal) Save() error {
	if j.path == "" {
		return nil
	}
	if err := os.MkdirAll(filepath.Dir(j.path), 0o700); err != nil {
		return err
	}
	b, err := json.MarshalIndent(j, "", "  ")
	if err != nil {
		return err
	}
	tmp := j.path + ".tmp"
	if err := os.WriteFile(tmp, b, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, j.path)
}

// entry returns the live record for pkg: the newest one not yet restored.
func (j *Journal) entry(pkg string) *Entry {
	for i := len(j.Entries) - 1; i >= 0; i-- {
		e := &j.Entries[i]
		if e.Package == pkg && (e.State == StateDisabled || e.State == StatePending) {
			return e
		}
	}
	return nil
}

// Off lists packages tvf turned off that are still off, newest first.
func (j *Journal) Off() []string {
	var out []string
	seen := map[string]bool{}
	for i := len(j.Entries) - 1; i >= 0; i-- {
		e := j.Entries[i]
		if (e.State == StateDisabled || e.State == StatePending) && !seen[e.Package] {
			seen[e.Package] = true
			out = append(out, e.Package)
		}
	}
	return out
}
