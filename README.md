# tv-freedom

**Take your Android TV or Google TV back.** No ads on the home screen, no tracking in the background, no root, no flashing.

Every clean-up is a ten-minute trial. A timer runs on the TV itself, and unless you press Keep, the TV turns everything back on. Nothing is ever deleted.

> **Alpha.** It works, it has rough edges, and it is being worked on. If you try it, please [tell us how it went on your TV](../../issues/new/choose). Reports from real TVs are what move this forward.

![The tv-freedom home screen: a greeting, the clock, a row of favorites and the rest of the apps](docs/screenshots/home.png)

| Every clean-up is a trial | You choose what goes |
|---|---|
| ![The trial: keep it this way, with ten minutes left](docs/screenshots/trial.png) | ![Clean up this TV, listing what would be turned off](docs/screenshots/cleanup.png) |

| One-press installs | Your favorites, your order |
|---|---|
| ![Get apps](docs/screenshots/apps.png) | ![Your apps](docs/screenshots/yourapps.png) |

## Features

**Home screen**
- A greeting, the clock, your favorites, then every app on the TV. No ads and no recommendation rows.
- The Home button on your remote opens it.
- Input switcher, weather, five looks, and a screensaver with media controls.

**Clean-up**
- Turns off the preinstalled apps that advertise, track what you watch, or report home.
- Runs on the TV, with no computer.
- A ten-minute trial every time, undone by the TV itself unless you keep it.
- 357 known packages across Sony, Xiaomi, Philips, Hisense, Skyworth, Sharp, Panasonic, Fire TV and more.

**Privacy**
- Block ads and trackers for the whole TV with one switch (Private DNS).
- Cut any app off from the internet entirely.
- Start WireGuard with the TV, so the tunnel is up the moment it turns on (`tvf vpn`).
- `tvf audit` shows which apps upload data, how much, and which can use the microphone.

**Phone remote**

<img src="docs/screenshots/remote-phone.png" alt="The phone remote, with the TV's screen mirrored at the top" width="240" align="right">

- A web page the TV serves. Open the address, type the code, done. Nothing to install on the phone.
- Mirror the TV's screen on your phone (works, still being tuned).
- Touch pad, volume, playback and power.
- Type on the TV from your phone's keyboard.
- Send a link, a photo or a video to the screen.
- Launch apps and install new ones.

**Apps**
- One press installs an app straight from its makers.
- Each download is checked against the maker's signature before it installs.
- Open-source TV apps from F-Droid are searchable in the same place.

**Voice**
- The microphone button opens tv-freedom, not Google Assistant.
- It sends what you say to an assistant you run yourself, and that assistant can drive the TV. Details in [core/README.md](core/README.md).

<br clear="right">

![Pairing a phone: the TV shows an address and a six-digit code](docs/screenshots/pair.png)

## Install

### On the TV

1. Get `tv-freedom-<version>.apk` from [Releases](../../releases) onto the TV and install it. A USB stick and a file manager work, and so does any downloader app.
2. Open tv-freedom and follow setup. It takes about a minute.
3. On the last step choose **Switch it on from this TV**. This hands the Home button and the microphone button to tv-freedom, and needs the TV's debugging switch once:
   - Settings, System, About: press OK on "Android TV OS build" seven times.
   - Developer options: switch on USB debugging (some brands call it network debugging).
   - Back in tv-freedom press Switch on, tick Always allow, then Allow.

Clean-up is under Settings, Privacy, Clean up this TV.

To go back: Clean up this TV, Put everything back, then uninstall tv-freedom.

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

- Tested mostly on the Google TV emulator and on one real TV.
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
