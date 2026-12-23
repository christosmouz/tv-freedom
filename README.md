# tv-freedom

**Take your Android TV or Google TV back.** No ads on the home screen, no tracking in the background, no root, no flashing.

Every clean-up is a ten-minute trial. A timer runs on the TV itself, and unless you press Keep, the TV turns everything back on. Nothing is ever deleted.

> **Alpha.** It works, it has rough edges, and it is being worked on. If you try it, please [tell us how it went on your TV](../../issues/new/choose). Reports from real TVs are what move this forward.

![The tv-freedom home screen: a greeting, the clock, a row of favorites and the rest of the apps](docs/screenshots/home.png)

| See what watches you | Know what changes before it does |
|---|---|
| ![Lock down this TV, listing what is closed and what is open](docs/screenshots/lockdown.png) | ![What it does and what may stop working, with Do it and Not now](docs/screenshots/review.png) |

![Get apps: categories on the left, apps with their icons and sizes on the right](docs/screenshots/apps.png)

## Features

**Home screen**
- A greeting, the clock, your favorites, then every app on the TV. No ads and no recommendation rows.
- The Home button on your remote opens it.
- Input switcher, weather, five looks, and a screensaver with media controls.

**Lock down this TV**
- One page that shows what watches and reports on this TV, what is closed and what is still open.
- One press closes what can be closed. You see what it does and what may stop working first.
- One press puts it all back.
- It covers content recognition (ACR), usage reporting, ads and trackers, updates, and which apps may use the microphone.
- What the app cannot check, it says it cannot check.

**Clean-up**
- Turns off the preinstalled apps that advertise, track what you watch, or report home.
- A ten-minute trial every time, undone by the TV itself unless you keep it.
- Knows 327 packages it can turn off, across Sony, Xiaomi, Philips, Hisense, Skyworth, Sharp, Panasonic, Fire TV and more.

**Privacy**
- Block ads and trackers for the whole TV with one switch (Private DNS). If your network does it already, the app says so and leaves it alone.
- Cut any app off from the internet entirely.
- Start WireGuard with the TV, so the tunnel is up the moment it turns on (`tvf vpn`).
- `tvf audit` shows which apps upload data, how much, and which can use the microphone.

**Apps**
- One press installs an app straight from its makers, checked against the maker's signature.
- Browse by category, or search. The open-source TV apps on F-Droid are in the same place.
- Add your own sources: an F-Droid repository, or a project on GitHub, GitLab or Codeberg. You see who signs an app before it installs.

**Phone remote**

A web page the TV serves. Scan the square on the TV and it opens. Nothing to install on the phone.

<p>
<img src="docs/screenshots/remote-phone.png" alt="The phone remote: what is playing, a direction pad and the main buttons" width="260">
<img src="docs/screenshots/remote-apps.png" alt="The app shelves on the phone remote" width="260">
</p>

- A direction pad: tap for one step, hold to run, swipe to move.
- A touch pad with a real pointer, for web pages and apps made for a mouse.
- See the TV's screen live, and type on the TV from your phone's keyboard in any language.
- What is playing, with seek, volume, a sleep timer and power.
- Open, find, install and remove apps without changing what is on the screen.
- Send a link, a photo or a video to the TV. On an iPhone, Send to TV can sit in the Share menu.

**If you run your own things**
- **Your services** opens what you host at home, such as Jellyfin, Immich or Home Assistant, in its app or in a browser. It is empty until you add something.
- **Your assistant** connects an AI agent you run yourself. The microphone button then opens it, it can answer in its own voice, and it can drive the TV. None is built in. Details in [core/README.md](core/README.md#voice).

Nothing here needs a server, a router setting or an account. There is no analytics. [What leaves the TV](core/README.md#what-leaves-the-tv) lists every connection the app makes.

## Install

### On the TV

1. Get `tv-freedom-<version>.apk` from [Releases](../../releases) onto the TV and install it. A USB stick and a file manager work, and so does any downloader app.
2. Open tv-freedom and follow setup. Every page can be skipped.
3. On **Take control of this TV**, setup walks you through three steps, once: open the TV's hidden developer options, turn on USB debugging (some brands call it network debugging), and choose Always allow. This is what lets tv-freedom use the Home button and turn apps off.

Lock down and Clean up are under Settings, Privacy.

To go back: open Lock down this TV, press Put everything back, then uninstall tv-freedom.

### From a computer

Download `tvf` for your system from [Releases](../../releases) and check it against `SHA256SUMS`, or build it:

```
go install github.com/christosmouz/tv-freedom/installer/cmd/tvf@latest
```

```
tvf audit -connect <tv address>   # look first, changes nothing
tvf plan                          # what would be turned off
tvf apply                         # turn it off, on trial
tvf confirm                       # keep it
tvf undo                          # put everything back
```

More in [installer/README.md](installer/README.md).

## Known limits

- Tested mostly on the Google TV emulator and on one real TV. The one-press lock down has only been run in full on the emulator.
- Content recognition is often built into the TV itself. The app shows what it can close and never promises that all of it is gone. [How it works](docs/blocking.md).
- Setup and the phone remote need the TV's network debugging. TVs that only offer the newer paired "Wireless debugging" are not covered yet.
- The phone remote is plain HTTP. Use it on a network you trust.
- The catalog is built from lists other owners published, which is why every run is a trial.
- The app checks this repository's releases for its own updates and installs one only if the signature matches.

## Contributing

The most useful thing you can send is a report from your TV: [open one here](../../issues/new/choose). Code and catalog changes are welcome too, see [CONTRIBUTING.md](CONTRIBUTING.md).

## Credits

The package catalog draws on lists published by [CleanYourTV](https://github.com/Gathin23/cleanyourtv), [dumbtv](https://github.com/humblemuzzu/dumbtv) and [Universal Android Debloater Next Generation](https://github.com/Universal-Debloater-Alliance/universal-android-debloater-next-generation). Blocklist sources are in [blocklists/README.md](blocklists/README.md). On-TV debugging uses [dadb](https://github.com/mobile-dev-inc/dadb). Weather data is by [Open-Meteo](https://open-meteo.com/).

## License

GPL-3.0. Third-party notices are in [NOTICE](NOTICE).
