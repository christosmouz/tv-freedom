package main

import (
	"os"
	"testing"
)

// TestGeneratedFilesFresh fails when tokens.json changed but the generated
// Kotlin or CSS was not regenerated: the TV app and the web remote must match.
func TestGeneratedFilesFresh(t *testing.T) {
	tk, err := load(tokensPath)
	if err != nil {
		t.Fatal(err)
	}
	for path, want := range map[string]string{kotlinPath: genKotlin(tk), cssPath: genCSS(tk)} {
		got, err := os.ReadFile(path)
		if err != nil {
			t.Fatalf("%s: %v (run: go run . -write)", path, err)
		}
		if string(got) != want {
			t.Errorf("%s is stale: run `go run . -write` in tools/designgen", path)
		}
	}
}

func TestArgb(t *testing.T) {
	for in, want := range map[string]string{"#FF5A4E": "0xFFFF5A4E", "#16171CD9": "0xD916171C", "#ffffff17": "0x17FFFFFF"} {
		if got, err := argb(in); err != nil || got != want {
			t.Errorf("argb(%s) = %s, %v; want %s", in, got, err, want)
		}
	}
	if _, err := argb("#12345"); err == nil {
		t.Error("short hex accepted")
	}
}

func TestKebab(t *testing.T) {
	for in, want := range map[string]string{"labelSecondary": "label-secondary", "title1": "title-1", "safeX": "safe-x", "xxl": "xxl"} {
		if got := kebab(in); got != want {
			t.Errorf("kebab(%s) = %s, want %s", in, got, want)
		}
	}
}
