// Command tvapps builds the list of F-Droid apps that are made for a TV, for
// the search box in Get apps.
//
// F-Droid has no "TV" category. An app counts as made for TV here when its
// listing ships a TV banner or TV screenshots, or its newest version requires
// a TV. Only apps whose newest version is one file for every kind of TV chip
// are kept, because the TV asks F-Droid for "the current version" by package
// name and must get a file it can run.
//
//	go run . -index path/to/index-v2.json -write -icons
//
// -icons also fetches each app's icon, checks it against the index and makes
// it small with cwebp (from the WebP tools), which has to be installed.
//
// The index is https://f-droid.org/repo/index-v2.json (about 77 MB).
package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

const (
	outPath  = "../../core/app/src/main/assets/catalog/fdroid-tv.json"
	iconPath = "../../core/app/src/main/assets/icons"
	repo     = "https://f-droid.org/repo"
)

// Left out on purpose, whatever their listing says.
var leftOut = map[string]string{
	"dev.daika.davy": "plays series from sites that have no right to show them",
}

type file struct {
	Name   string `json:"name"`
	SHA256 string `json:"sha256"`
	Size   int64  `json:"size"`
}

type localized map[string]string

func (l localized) best() string {
	if s := l["en-US"]; s != "" {
		return s
	}
	keys := make([]string, 0, len(l))
	for k := range l {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	for _, k := range keys {
		if strings.HasPrefix(k, "en") && l[k] != "" {
			return l[k]
		}
	}
	return ""
}

type index struct {
	Packages map[string]struct {
		Metadata struct {
			Name            localized                  `json:"name"`
			Summary         localized                  `json:"summary"`
			TVBanner        map[string]json.RawMessage `json:"tvBanner"`
			Screenshots     map[string]json.RawMessage `json:"screenshots"`
			PreferredSigner string                     `json:"preferredSigner"`
			Icon            map[string]file            `json:"icon"`
		} `json:"metadata"`
		Versions map[string]struct {
			File     file `json:"file"`
			Manifest struct {
				VersionCode int64    `json:"versionCode"`
				NativeCode  []string `json:"nativecode"`
				Features    []struct {
					Name string `json:"name"`
				} `json:"features"`
				Signer struct {
					SHA256 []string `json:"sha256"`
				} `json:"signer"`
			} `json:"manifest"`
		} `json:"versions"`
	} `json:"packages"`
}

// App is one entry of the list the TV app reads.
type App struct {
	Package string `json:"p"`
	Name    string `json:"n"`
	Summary string `json:"s"`
	Signer  string `json:"c"`
	MB      int64  `json:"m"`

	icon file
}

type output struct {
	Source    string `json:"source"`
	License   string `json:"license"`
	Generated string `json:"generated"`
	Apps      []App  `json:"apps"`
}

func main() {
	in := flag.String("index", "", "path to F-Droid's index-v2.json")
	write := flag.Bool("write", false, "write the list into the TV app's assets")
	icons := flag.Bool("icons", false, "fetch the apps' icons too")
	flag.Parse()
	if *in == "" {
		log.Fatal("give -index: download https://f-droid.org/repo/index-v2.json first")
	}
	raw, err := os.ReadFile(*in)
	if err != nil {
		log.Fatal(err)
	}
	var idx index
	if err := json.Unmarshal(raw, &idx); err != nil {
		log.Fatal(err)
	}

	var apps []App
	skippedSplit := 0
	for pkg, p := range idx.Packages {
		var newest int64 = -1
		var abis, signers []string
		var size int64
		leanback := false
		for _, v := range p.Versions {
			if v.Manifest.VersionCode <= newest {
				continue
			}
			newest = v.Manifest.VersionCode
			abis = v.Manifest.NativeCode
			signers = v.Manifest.Signer.SHA256
			size = v.File.Size
			leanback = false
			for _, f := range v.Manifest.Features {
				if strings.Contains(f.Name, "leanback") {
					leanback = true
				}
			}
		}
		if newest < 0 || leftOut[pkg] != "" {
			continue
		}
		_, shots := p.Metadata.Screenshots["tv"]
		if !leanback && !shots && len(p.Metadata.TVBanner) == 0 {
			continue
		}
		name := strings.TrimSpace(p.Metadata.Name.best())
		if name == "" || strings.Contains(strings.ToLower(name), "non-reproducible") {
			continue
		}
		if len(abis) > 0 && !(has(abis, "arm64-v8a") && has(abis, "armeabi-v7a")) {
			skippedSplit++
			continue
		}
		signer := p.Metadata.PreferredSigner
		if signer == "" && len(signers) > 0 {
			signer = signers[0]
		}
		if len(signer) != 64 {
			continue
		}
		icon := p.Metadata.Icon["en-US"]
		if icon.Name == "" {
			for _, i := range p.Metadata.Icon {
				icon = i
			}
		}
		apps = append(apps, App{pkg, name, strings.TrimSpace(p.Metadata.Summary.best()), signer, max(1, (size+500_000)/1_000_000), icon})
	}
	sort.Slice(apps, func(i, j int) bool { return strings.ToLower(apps[i].Name) < strings.ToLower(apps[j].Name) })

	out := output{
		Source:    "https://f-droid.org/repo/index-v2.json",
		License:   "Names and summaries come from F-Droid's app listings (fdroiddata, AGPL-3.0-or-later, and the apps' own descriptions).",
		Generated: time.Now().UTC().Format("2006-01-02"),
		Apps:      apps,
	}
	data, err := json.MarshalIndent(out, "", " ")
	if err != nil {
		log.Fatal(err)
	}
	fmt.Printf("%d apps made for TV (%d left out: one file per chip type)\n", len(apps), skippedSplit)
	if !*write {
		return
	}
	if err := os.WriteFile(outPath, append(data, '\n'), 0o644); err != nil {
		log.Fatal(err)
	}
	fmt.Println("wrote", outPath)
	if *icons {
		for _, a := range apps {
			if err := saveIcon(a); err != nil {
				fmt.Printf("no icon for %s: %v\n", a.Package, err)
			}
		}
	}
}

// saveIcon fetches one icon, refuses it unless it is the file the index names,
// and writes it at the size the TV shows.
func saveIcon(a App) error {
	to := filepath.Join(iconPath, a.Package+".webp")
	if _, err := os.Stat(to); err == nil {
		return nil // The catalog's own picture of the app.
	}
	if a.icon.Name == "" {
		return fmt.Errorf("the listing has none")
	}
	req, err := http.NewRequest("GET", repo+a.icon.Name, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", "tv-freedom")
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	data, err := io.ReadAll(io.LimitReader(res.Body, 8<<20))
	if err != nil {
		return err
	}
	if sum := sha256.Sum256(data); hex.EncodeToString(sum[:]) != a.icon.SHA256 {
		return fmt.Errorf("not the file the index names (HTTP %d)", res.StatusCode)
	}
	tmp, err := os.CreateTemp("", "icon-*.png")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	if _, err := tmp.Write(data); err != nil {
		return err
	}
	tmp.Close()
	if out, err := exec.Command("cwebp", "-quiet", "-q", "85", "-resize", "128", "128", tmp.Name(), "-o", to).CombinedOutput(); err != nil {
		return fmt.Errorf("cwebp: %v %s", err, out)
	}
	return nil
}

func has(list []string, s string) bool {
	for _, x := range list {
		if x == s {
			return true
		}
	}
	return false
}
