# tvf

The computer tool for tv-freedom. One file, and the only thing it needs is `adb`.

Use it to see what your TV sends before you change anything, and to do the clean-up from a computer. Everything it does can also be done [on the TV](../README.md#install), except turning off Google's own services.

## Before you start

On the TV: Settings, System, About, press OK on "Android TV OS build" seven times. Then switch on network debugging in Developer options (the wording varies by brand). Accept the prompt on the TV the first time tvf connects.

## Look first: `tvf audit`

Reads, and changes nothing.

```
tvf audit -connect 192.168.1.50
```

- **Who sends data.** Upload and download per app, from the TV's own traffic counters.
- **Microphone and camera.** Which apps hold the permission, and every recorded use.
- **Flagged packages.** Known ad, content-recognition, telemetry and always-listening components.
- **Who sits where.** The home screen, assistant, keyboard and accessibility services.
- **Exposure.** An open debugging port, unusual keyboards, services that can read the screen.

| Flag | |
|---|---|
| `-connect HOST[:PORT]` | Connect over the network first (port 5555 by default) |
| `-s SERIAL` | Pick a device when several are connected |
| `-json FILE` | Write the full report as JSON |
| `-raw DIR` | Save the raw command output, for bug reports. Contains device identifiers |
| `-replay DIR` | Rebuild a report from a `-raw` directory, without the TV |

## Clean up: `tvf plan`, `apply`, `confirm`, `undo`

```
tvf plan        # what would be turned off; changes nothing
tvf apply       # turn it off, on a ten-minute trial
tvf confirm     # keep it
tvf undo        # turn everything tvf turned off back on
tvf status
```

Why it is safe on a TV you cannot reflash:

- **Only known packages.** tvf touches a package only if its catalog names it. Anything else is left alone.
- **Nothing is deleted.** Packages are turned off, which the same tool can always reverse. Each change is written down on your computer and on the TV before it is made. `tvf undo` only turns on what tvf turned off.
- **Every run is a trial.** Before the first change, tvf starts a timer on the TV itself. Without `tvf confirm`, the TV turns everything back on when the timer ends, even if your computer is off. If the TV restarts mid-trial, the tv-freedom app on the TV finishes the job once it can reach the TV's debugging service. Without the app, the next tvf command does.
- **The TV stays usable.** A home screen is turned off only if another one is installed. The keyboard, the remote service, the web engine and the installer are never touched.

What gets turned off:

| | Packages | How |
|---|---|---|
| Standard | Ads, content recognition, telemetry, Google's assistant if you have set another | `tvf apply` |
| Optional | Demo modes, manuals, preinstalled leftovers | `tvf apply -thorough`, or name them with `-also` |
| De-Google | Play Services and the Play Store | `tvf apply -mode degoogle` |

In de-Google mode tvf opens Netflix, Prime Video and Disney+ after the change (plus anything passed with `-protect`) and reverts everything if one of them no longer opens. It cannot see whether a video plays, so play something yourself before you confirm.

## Set up the TV app: `tvf setup`

Gives the tv-freedom app the things Android TV has no on-screen switch for: the microphone button, one-press installs, the screensaver and its media controls, cutting apps off, and Private DNS. Safe to run again. The app can also do this itself, from its last setup step.

## Start a VPN with the TV: `tvf vpn`

```
tvf vpn com.wireguard.android
tvf vpn off
```

Makes a VPN app start with the TV and reconnect by itself, using Android's always-on VPN setting, which TVs have but do not show. The tunnel has to exist and have been switched on once in the VPN app.

Tested on a real TV with WireGuard: the tunnel is up as soon as the TV turns on, with nothing pressed.

## The catalog

[`internal/known/packages.json`](internal/known/packages.json) lists what tvf may turn off and what it must never touch. An entry has:

- `category`: ads, acr (content recognition), telemetry, bloat, google, or `keep` for packages that must never be turned off.
- `level`: standard, optional or degoogle.
- `requires`: what must be there first, such as another home screen, assistant or screensaver.
- `not_on`: makes it is never turned off on, because owners lost something they need.
- `brands` and `source`: where it was seen, and a public page someone can check.
- `reports`: how many owners' published lists turn it off.
- `note`: what it does, in plain words.

To add your TV's packages, see [CONTRIBUTING.md](../CONTRIBUTING.md).

## Build

Needs Go 1.23.

```
go build -o tvf ./cmd/tvf
go test ./...
```
