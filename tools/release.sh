#!/bin/sh
# Builds everything a release holds into dist/: tvf for each desktop system,
# the TV app, the phone app, and SHA256SUMS over all of it.
#
#   tools/release.sh 0.1.0
#
# Both apps are signed with the key named by release.signing in
# core/local.properties and phone/local.properties. Without that key the
# script stops: an app signed with a debug key must not be handed out.
set -eu
version=${1:?usage: tools/release.sh VERSION}
root=$(cd "$(dirname "$0")/.." && pwd)
out="$root/dist"
rm -rf "$out"
mkdir -p "$out"

for app in core phone; do
    grep -q '^release.signing=' "$root/$app/local.properties" 2>/dev/null || {
        echo "no release.signing in $app/local.properties: not building an app to hand out" >&2
        exit 1
    }
done

cd "$root/installer"
for target in darwin/arm64 darwin/amd64 linux/amd64 linux/arm64 windows/amd64; do
    os=${target%/*}
    arch=${target#*/}
    name="tvf-$version-$os-$arch"
    [ "$os" = windows ] && name="$name.exe"
    CGO_ENABLED=0 GOOS=$os GOARCH=$arch go build -trimpath \
        -ldflags "-s -w -X main.version=$version" -o "$out/$name" ./cmd/tvf
done

cd "$root/core"
./gradlew --quiet :app:assembleRelease
cp app/build/outputs/apk/release/app-release.apk "$out/tv-freedom-$version.apk"
cd "$root/phone"
./gradlew --quiet :app:assembleRelease
# Not "tv-freedom-...": the TV looks for its own update by that name.
cp app/build/outputs/apk/release/app-release.apk "$out/phone-remote.apk"

cd "$out"
if command -v sha256sum >/dev/null 2>&1; then sha256sum -- * > SHA256SUMS; else shasum -a 256 -- * > SHA256SUMS; fi
cat SHA256SUMS
