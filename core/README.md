# The TV app

The app that runs on the TV: package `org.tvfreedom.core`, Kotlin and Jetpack Compose, Android 8 and up.

For installing it, see the [main README](../README.md#install). This page says what each part does, what leaves the TV, and how to build it.

## Contents

- [Home](#home)
- [Apps](#apps)
- [Lock down this TV](#lock-down-this-tv)
- [Clean up this TV](#clean-up-this-tv)
- [Privacy](#privacy)
- [Phone remote](#phone-remote)
- [Your services](#your-services)
- [Voice](#voice)
- [Screensaver, weather, speed test](#screensaver-weather-speed-test)
- [What leaves the TV](#what-leaves-the-tv)
- [Build](#build)
- [Source layout](#source-layout)

## Home

The time leads, with a greeting above it and the date and weather below. Then Favorites, then every other app on the TV. Hold OK on an app to move it, or put them in order on the phone. TV apps and sideloaded phone apps are listed together, so nothing needs a shortcut app to show up.

- **Inputs.** The plug button at the top right lists the TV's sockets (HDMI, AV), the ones with something plugged in first.
- **Settings.** The gear opens one screen with five groups: Appearance, Your apps, What watches you, This TV, Phones and server. A paired phone has the same five.
- **Looks.** Six backgrounds, settings pages in color, light, dark or by time of day, larger text, 12 or 24 hour clock, apps per row, your name in the greeting.
- **Home button.** An accessibility service brings tv-freedom up when Home is pressed, on TVs that do not let another app be the home screen.
- **Other buttons.** The same service opens what you chose under Settings, This TV, Buttons on the remote.

Works with a remote, a mouse and touch.

## Apps

**Get apps** installs with one press. The app downloads the newest release from the makers' own release page, checks that it is signed with the certificate pinned in `store/Catalog.kt`, and hands it to Android's installer. If the installed app turns out to carry a different signature, it is removed again.

- Closed apps people expect on a TV (Netflix, Prime Video, Disney+, Spotify and others) are listed too. Those open their page in the store on the TV.
- **Search** covers the catalog and the open-source apps F-Droid lists as made for a TV. That list ships inside the app, so typing sends nothing anywhere.
- **Updates** checks the apps that came from Get apps, twice a day at most, and installs with the same checks. tv-freedom checks for itself the same way, and also sees releases marked as pre-release. Versions up to 0.2.1 do not.

**Your sources** adds places the app does not know: an F-Droid repository, or a project on GitHub, GitLab or Codeberg. A repository's list has to be signed with the key you accepted when you added it. The first time you install an app from a source, the TV shows who signs it and asks. From then on only that signer can update it.

**Your apps** is one grid with three jobs: make an app a favorite, hide it, or uninstall it.

## Lock down this TV

Settings, What watches you, Lock down this TV reads the TV and shows what is closed and what is open: content recognition, reporting, updates, debugging, and which apps may use the microphone, install apps or read notifications. The button at the top closes what can be closed, after showing what it does and what may stop working. Put everything back undoes it, and `tvf lockdown undo` does the same from a computer if the app is gone.

How each part works, and where it stops, is in [docs/blocking.md](../docs/blocking.md#one-page-for-all-of-it).

## Clean up this TV

Settings, What watches you, Clean up this TV turns off the preinstalled apps that advertise, track or report home. It does what `tvf apply` does, with no computer: the app connects to the TV's own debugging service, Android asks you once, and from then on the app can switch packages off and on.

The rules:

- **Only what the catalog names.** Never the home screen in use, the keyboard, the assistant behind the mic button, or the streaming apps.
- **Off, never deleted.**
- **Every run is a ten-minute trial.** A timer on the TV turns everything back on unless you choose Keep. If the TV restarts in the middle, the trial ends and the app puts everything back once it can reach the debugging service.
- **Google's home screen goes last, and only with a way back.** The Home button has to open tv-freedom, and the TV has to have let the app in again after a restart without asking. If the app keeps stopping, the TV turns it on again and opens it.
- **An uninstall brings everything back.** While anything is off, a small loop on the TV notices when tv-freedom is uninstalled and turns on everything on the list. It looks every 20 seconds while Google's home screen is off, and every minute otherwise. The app starts it over the debugging link, so it does not run after a restart until the TV has let the app in, or once debugging is closed.
- **Google's home screen stays on from Android 14.** Owners report TVs that crash over and over without it.
- **You can always go back.** Put everything back, or press any app that is off.

"Choose myself" also lists the packages that do something you may use, grouped by what may stop. Each one is left on unless you pick it. "What is off" lists what tv-freedom turned off, with the date, and "Something stopped working" leads from a fault to the likely app. A paired phone can do all of this too.

After a firmware update a TV can switch packages back on. The gear on Home then shows a dot, and the page offers to turn them off again.

It needs the TV's network debugging to be on, in developer options. TVs that only have the newer paired "Wireless debugging" are not covered yet. Play Services and the Play Store are left to the [computer tool](../installer/README.md).

## Privacy

- **Block ads and trackers.** Sets Android's Private DNS to Control D, AdGuard DNS or Mullvad DNS. It covers every app and uses no VPN slot. Each choice is checked right after you make it and taken back if the TV cannot reach it. If your network filters already, the first press says so and changes nothing.
- **Cut off apps.** Pick apps that get no internet at all. Tracking packages found on the TV are listed first. See [docs/blocking.md](../docs/blocking.md) for how it works and its limits.
- **WireGuard.** Opens the VPN app if one is installed and shows whether a VPN is connected.
- **What's on this TV.** Builds a list of the model and every preinstalled package, and serves it on your home network at an address only the TV's screen shows, while the page is open. It holds no serial number, account or network detail. It is what to attach to a [TV report](../../../issues/new/choose).

## Phone remote

The TV serves a web page on port 8770. Scan the square the TV shows, or open the address and type the six-digit code once.

- **See the TV's screen** on the phone, live. Some TVs keep the video itself out of it: menus and apps show, the film stays black. For YouTube the phone then plays the same video in step.
- One surface: swipe to move, tap anywhere for OK, hold for a long press.
- Pointer on the TV: move to point, tap to click, two fingers to scroll. The pointer hides after a few seconds.
- The phone's keyboard opens when the TV wants text. While a phone types, the TV uses a keyboard of this app that shows nothing. The owner's own comes back with a press on the TV's remote, when the phone is gone, and whenever the app starts.
- YouTube draws its own search page and never asks for a keyboard. There the app follows YouTube's own notes in the TV's log about which page is open. Nothing of that is kept.
- What is playing with seek, volume, power, screensaver and a sleep timer.
- Turn the TV on again. While its screen is off the TV sleeps more lightly, so it still hears a paired phone. That uses a little more power, and "Turn on from the phone" on the TV's Phone remote page switches it off. Some TVs go fully to sleep anyway: then only their own remote wakes them, and the page says so.
- Type from the phone's keyboard, in any language.
- Your assistant, once one is connected (see [Voice](#voice)).
- Send a link, a photo or a video. For an iPhone's Share menu, More has a shortcut to add once.
- Open, find, install and remove apps. The TV keeps showing what it was showing.

Each phone gets its own key when it pairs. Wrong codes are rate limited, and "Forget all phones" on the TV cancels every key. The page is plain HTTP, so use it on a network you trust.

While the phone remote is on, the TV tells the home network its name, so that the [Android app](../phone/README.md) finds it by itself.

## Your services

Settings, Phones and server, Your services holds the addresses of things you host, such as Jellyfin, Immich, Home Assistant or a router page. Pressing one opens its app if the TV has it, or a browser. They appear on this page only: not on Home and not on the phone remote.

**Look on my network** finds them for you. It runs only when you press it, asks devices to announce themselves, and tries a short list of ports on the addresses next to the TV's. Nothing is added until you pick it.

## Voice

Once tv-freedom is the TV's assistant, the microphone button on the remote opens its voice panel. The panel records until you stop talking, sends the recording to the assistant you connected, then shows and speaks the reply. No assistant is built in.

### Connecting your own assistant

From the phone remote: tap the TV's name at the top, then **Your assistant**.

- **Address and key.** Where your assistant listens, and the key it expects from the TV. Both are stored in the app's private storage.
- **A key for the assistant.** If your assistant should also open apps and press buttons, make a key for it on the same page. It is shown once. It can do what a paired phone can, except hand out more keys.
- **What your assistant receives.** One HTTP POST to `/tv/turn`, with the first key as a bearer header. From a microphone it is a WAV file (`Content-Type: audio/wav`). Typed on the phone remote it is JSON: `{"text": "..."}`. It answers with JSON: `{"heard": "...", "say": "...", "error": null}`. An assistant that only takes voice can answer typed words with status 415.
- **Its own voice (optional).** When the reply will be read aloud, the request says so: `"voice": true` in the JSON, or an `X-Voice: 1` header with a WAV. The answer may then carry `"audio"`, a WAV file in base64. It is played instead of the TV's or the phone's voice. The whole answer can be up to 6 MB. An assistant that ignores this works the same.
- **Answering in parts (optional).** For the microphone the TV also accepts `application/x-ndjson`: one JSON object per line, sent as soon as it is ready. First `{"heard": "..."}`, then `{"say": "...", "error": null}`, then `{"audio": "..."}` for each sentence, a WAV in base64. The TV shows and plays each part as it arrives, so long answers start sooner.
- **Asking from the phone.** The assistant has its own button on the remote. Give it a name in the same place you set its address. Questions go through the TV, so the key never reaches the phone.
- **How your assistant controls the TV.** The same API the phone remote uses, on port 8770, with its own key in an `x-tvf-key` header.
- **Which microphone.** The remote's, when the TV routes it to apps. Otherwise the TV's own, only while the panel is open.

Both directions are plain HTTP unless your assistant's address starts with `https://`. Keep them on your home network or a VPN into it.

The Android TV Remote Service (`com.google.android.tv.remote.service`) has to stay on. It is what routes the remote's microphone to the assistant, and the catalog never turns it off.

## Screensaver, weather, speed test

- **Screensaver.** Eight to choose from. Sky, Mountains and Sea follow the hour and, once you pick a town, its weather. Your photos come from an Immich server or a phone. If something is playing, a card shows it, and the remote controls it without waking the TV: OK plays or pauses, left and right skip.
- **Weather.** Off until you pick a town. Then the temperature sits beside the clock, and the page shows today and the next three days.
- **Speed test.** Response time, download and upload in about twenty seconds.

## What leaves the TV

Nothing, until you use one of these. Some go on by themselves once you use them: the check for updates and for your sources, twice a day at most, which also covers tv-freedom itself; the weather, while Home is on screen; and the YouTube lookup, while a phone is watching the screen.

| Feature | What is sent | Where |
|---|---|---|
| Get apps, Updates | A request for the newest release of each app | The makers' release pages, F-Droid |
| Your sources | A request for the list, the icons and the apps | The sources you added |
| Search your app store | The words you searched for, when you press it | The app store on the TV |
| Weather | The town's coordinates, rounded to two decimals. Text you type when searching for a town | open-meteo.com |
| Speed test | Test traffic | speed.cloudflare.com |
| Block ads and trackers | The TV's name lookups | The DNS service you chose |
| Lock down this TV, Block ads and trackers | A few lookups of known tracker names and f-droid.org, to see whether they are blocked | The name server the TV uses |
| Your services, Look on my network | Requests to the services, and to nearby addresses when you press Look | Your own network, or the address you typed |
| Your photos | The key you gave, and requests for photos | Your own Immich server |
| Voice, asking from the phone | The recording, or the words you typed | The assistant you connected |
| Live screen, while YouTube plays | The title of the video, to find it and play it on the phone | youtube.com |
| A YouTube link pasted on the phone | The phone, not the TV, fetches the video's picture | i.ytimg.com |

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

`tvf setup` makes the grants Android TV has no on-screen switch for. On the TV, "Take control of this TV" in setup does the same.

To remove it: Clean up this TV, Put everything back, then `adb uninstall org.tvfreedom.core`.

## Source layout

| Folder | What is in it |
|---|---|
| `home/` | Home screen, app list, inputs, the Home button service |
| `setup/` | First-run setup |
| `settings/` | Settings and Your apps |
| `store/` | Get apps, the pinned catalog, installer, updates |
| `tv/` | Lock down, clean-up, the on-TV debugging link, the TV report |
| `services/` | Your services |
| `shield/` | Cut off apps |
| `remote/` | The phone remote's server, input and screen view |
| `voice/` | Voice panel, microphone capture, the assistant link |
| `dream/`, `photos/` | Screensavers, and the photos for them |
| `weather/`, `speed/` | Weather and speed test |
| `ui/` | Theme, components and motion, generated from `design/tokens.json` |
