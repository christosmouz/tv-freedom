# The TV app

The app that runs on the TV: package `org.tvfreedom.core`, Kotlin and Jetpack Compose, Android 8 and up.

For installing it, see the [main README](../README.md#install). This page says what each part does, what leaves the TV, and how to build it.

## Contents

- [Home](#home)
- [Apps](#apps)
- [Clean up this TV](#clean-up-this-tv)
- [Privacy](#privacy)
- [Phone remote](#phone-remote)
- [Voice](#voice)
- [Screensaver, weather, speed test](#screensaver-weather-speed-test)
- [What leaves the TV](#what-leaves-the-tv)
- [Build](#build)
- [Source layout](#source-layout)

## Home

The time leads, with a greeting above it and the date and weather below. Then Favorites, then every other app on the TV. TV apps and sideloaded phone apps are listed together, so nothing needs a shortcut app to show up.

- **Inputs.** The plug button at the top right lists the TV's sockets (HDMI, AV), the ones with something plugged in first.
- **Settings.** The gear opens one screen with four headings: Apps, Privacy, Home screen, Tools.
- **Looks.** Five backgrounds, 12 or 24 hour clock, apps per row, your name in the greeting.
- **Home button.** An accessibility service brings tv-freedom up when Home is pressed, on TVs that do not let another app be the home screen.

Works with a remote, a mouse and touch.

## Apps

**Get apps** installs with one press. The app downloads the newest release from the makers' own release page, checks that it is signed with the certificate pinned in `store/Catalog.kt`, and hands it to Android's installer. If the installed app turns out to carry a different signature, it is removed again.

- Closed apps people expect on a TV (Netflix, Prime Video, Disney+, Spotify and others) are listed too. Those open their page in the store on the TV.
- **Search** covers the catalog and the open-source apps F-Droid lists as made for a TV. That list ships inside the app, so typing sends nothing anywhere.
- **Updates** checks the apps that came from Get apps, twice a day at most, and installs with the same checks. tv-freedom updates itself the same way, from this repository's releases.

**Your apps** is one grid with three jobs: make an app a favorite, hide it, or uninstall it.

## Clean up this TV

Settings, Privacy, Clean up this TV turns off the preinstalled apps that advertise, track or report home. It does what `tvf apply` does, with no computer: the app connects to the TV's own debugging service, Android asks you once, and from then on the app can switch packages off and on.

The rules:

- **Only what the catalog names.** Never the home screen in use, the keyboard, the assistant behind the mic button, or the streaming apps.
- **Off, never deleted.**
- **Every run is a ten-minute trial.** A timer on the TV turns everything back on unless you choose Keep.
- **You can always go back.** Put everything back, or press any app that is off.

"More you can turn off" lists the optional packages (demo modes, manuals, leftovers). Each one is left on unless you pick it.

After a firmware update a TV can switch packages back on. The gear on Home then shows a dot, and the page offers to turn them off again.

It needs the TV's network debugging to be on, in developer options. TVs that only have the newer paired "Wireless debugging" are not covered yet. Play Services and the Play Store are left to the [computer tool](../installer/README.md).

## Privacy

- **Block ads and trackers.** Sets Android's Private DNS to AdGuard DNS or Mullvad DNS. It covers every app and uses no VPN slot. Each choice is checked right after you make it and taken back if the TV cannot reach it.
- **Cut off apps.** Pick apps that get no internet at all. Tracking packages found on the TV are listed first. See [docs/blocking.md](../docs/blocking.md) for how it works and its limits.
- **WireGuard.** Opens the VPN app if one is installed and shows whether a VPN is connected.
- **What's on this TV.** Builds a list of the model and every preinstalled package, and serves it on your home network at an address only the TV's screen shows, while the page is open. It holds no serial number, account or network detail. It is what to attach to a [TV report](../../../issues/new/choose).

## Phone remote

The TV serves a web page on port 8770. Open the address the TV shows and type the six-digit code once.

- **Mirror the TV's screen** on the phone. It works and is still being tuned.
- Touch pad, keys, volume and power.
- Type from the phone's keyboard.
- Send a link, a photo or a video.
- Launch apps and install new ones.

Each phone gets its own key when it pairs. Wrong codes are rate limited, and "Forget all phones" on the TV cancels every key. The page is plain HTTP, so use it on a network you trust.

## Voice

Once tv-freedom is the TV's assistant, the microphone button on the remote opens its voice panel. The panel records until you stop talking, sends the recording to the assistant you connected, then shows and speaks the reply. No assistant is built in.

### Connecting your own assistant

From the phone remote: tap the TV's name at the top, then **Your assistant**.

- **Address and key.** Where your assistant listens, and the key it expects from the TV. Both are stored in the app's private storage.
- **A key for the assistant.** If your assistant should also open apps and press buttons, make a key for it on the same page. It is shown once. It can do what a paired phone can, except hand out more keys.
- **What your assistant receives.** One HTTP POST of a WAV file to `/tv/turn`, with the first key as a bearer header. It answers with JSON: what it heard and what to say.
- **How your assistant controls the TV.** The same API the phone remote uses, on port 8770, with its own key in an `x-tvf-key` header.
- **Which microphone.** The remote's, when the TV routes it to apps. Otherwise the TV's own, only while the panel is open.

Both directions are plain HTTP unless your assistant's address starts with `https://`. Keep them on your home network or a VPN into it.

The Android TV Remote Service (`com.google.android.tv.remote.service`) has to stay on. It is what routes the remote's microphone to the assistant, and the catalog never turns it off.

## Screensaver, weather, speed test

- **Screensaver.** The time and date, drifting slowly so nothing burns in. If something is playing, a card shows it, and the remote controls it without waking the TV: OK plays or pauses, left and right skip.
- **Weather.** Off until you pick a town. Then the temperature sits beside the clock, and the page shows today and the next three days.
- **Speed test.** Response time, download and upload in about twenty seconds.

## What leaves the TV

Nothing, until you use one of these:

| Feature | What is sent | Where |
|---|---|---|
| Get apps, Updates | A request for the newest release of each app | The makers' release pages, F-Droid |
| Weather | The town's coordinates, rounded to two decimals. Text you type when searching for a town | open-meteo.com |
| Speed test | Test traffic | speed.cloudflare.com |
| Block ads and trackers | The TV's name lookups | The DNS service you chose |
| Voice | The recording | The assistant you connected |

The TV's location is never read, and the app holds no location permission. There is no account and no analytics.

## Build

Needs JDK 17 and the Android SDK (compileSdk 34).

```
./gradlew :app:assembleDebug      # for development
./gradlew :app:assembleRelease    # shrunk and optimized, for a TV
```

A release build is signed with the key named by `release.signing` in `local.properties`: the path of a properties file with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, kept outside the repository. Without it the build carries the debug signature.

To install and switch it on from a computer:

```
adb install -r app/build/outputs/apk/release/app-release.apk
tvf setup
```

`tvf setup` makes the grants Android TV has no on-screen switch for. On the TV, "Switch it on from this TV" in setup does the same.

To remove it: Clean up this TV, Put everything back, then `adb uninstall org.tvfreedom.core`.

## Source layout

| Folder | What is in it |
|---|---|
| `home/` | Home screen, app list, inputs, the Home button service |
| `setup/` | First-run setup |
| `settings/` | Settings and Your apps |
| `store/` | Get apps, the pinned catalog, installer, updates |
| `tv/` | Clean-up, the on-TV debugging link, the TV report |
| `shield/` | Cut off apps |
| `remote/` | The phone remote's server, input and screen view |
| `voice/` | Voice panel, microphone capture, the assistant link |
| `dream/` | Screensaver |
| `weather/`, `speed/` | Weather and speed test |
| `ui/` | Theme, components and motion, generated from `design/tokens.json` |
