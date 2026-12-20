// Command tvapps builds the list of F-Droid apps that are made for a TV, for
// the search box in Get apps.
//
// F-Droid has no "TV" category. An app counts as made for TV here when its
// listing ships a TV banner or TV screenshots, or its newest version requires
// a TV. Only apps whose newest version is one file for every kind of TV chip
// are kept, because the TV asks F-Droid for "the current version" by package
// name and must get a file it can run.
//
//	go run . -index path/to/index-v2.json -write
//
// The index is https://f-droid.org/repo/index-v2.json (about 77 MB).
package main

import (
	"encoding/json"
	"flag"
	"fmt"
	"log"
	"os"
	"sort"
	"strings"
	"time"
)

const outPath = "../../core/app/src/main/assets/catalog/fdroid-tv.json"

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
		} `json:"metadata"`
		Versions map[string]struct {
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
		leanback := false
		for _, v := range p.Versions {
			if v.Manifest.VersionCode <= newest {
				continue
			}
			newest = v.Manifest.VersionCode
			abis = v.Manifest.NativeCode
			signers = v.Manifest.Signer.SHA256
			leanback = false
			for _, f := range v.Manifest.Features {
				if strings.Contains(f.Name, "leanback") {
					leanback = true
				}
			}
		}
		if newest < 0 {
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
		apps = append(apps, App{pkg, name, strings.TrimSpace(p.Metadata.Summary.best()), signer})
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
}

func has(list []string, s string) bool {
	for _, x := range list {
		if x == s {
			return true
		}
	}
	return false
}
