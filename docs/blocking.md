# How tv-freedom stops a TV reporting what you watch

A list of server names is the usual answer, and the weakest one: the maker moves to new servers and the list is out of date. tv-freedom starts from the strongest tool and works down. Only the last layer depends on knowing an address.

| Layer | What it does | Works on |
|---|---|---|
| 1. Turn the collector off | The package runs no code | Android TV, Google TV, Fire TV |
| 2. Cut the app off | The app reaches no server at all | Android TV, Google TV, Fire TV |
| 3. The menu switch | Asks the maker's software to stop | Every brand, where one exists |
| 4. Server lists | Blocks known addresses on your network | Every brand |

## 1. Turn the collector off

Clean up this TV, or `tvf apply`, turns off the package that does the collecting. A package that is off runs no code, so it does not matter where it would have sent anything.

The catalog names content-recognition packages per brand: Samba (Sony, Philips), Anoki (Sharp, Thomson), Alphonso (Xiaomi), Inscape (Philips), Hisense's and Skyworth's own, and Fire TV's. Each entry links the public page it was read from.

## 2. Cut the app off from the internet

Some collectors cannot be turned off safely, because the same service also does a job the TV needs, such as delivering firmware updates. For those, and for any app you do not trust, the TV app has **Cut off apps**.

Android lets one app act as the TV's VPN and name the apps it applies to. tv-freedom names only the cut-off apps and drops everything they send. They reach no server by any name or address, including ones that do not exist yet. Every other app keeps its normal connection and never passes through tv-freedom. The page shows how many times each cut-off app tried.

Limits:

- **Shared identities.** Some parts of the system share one identity and cannot be cut off one at a time. The page says so and points to layer 1.
- **One VPN at a time.** While WireGuard or another VPN is connected, the cut-off is off, and the page says so.
- **A few seconds at start-up.** The cut-off comes back when the TV has finished starting. Until then a cut-off app can reach the network.
- **Privileged system apps** can be built to ignore a VPN. None is known to.

## 3. The menu switch

Each brand file in [`blocklists/`](../blocklists/) starts with where the maker's own switch is. Use it, but do not rely on it: one study found Samsung's and Vizio's switches often changed nothing.

## 4. Server lists

[`blocklists/`](../blocklists/) has one list per brand for a DNS blocker on your network. This is the only layer for Samsung, LG, Vizio and Roku. Its README explains how TVs get around DNS blockers and how to stop that.

On the TV itself, **Block ads and trackers** sets Android's Private DNS to a filtering service, which covers every app without a blocker on your network.

## Starting a VPN with the TV

Android TV has an always-on VPN setting and no screen for it. `tvf vpn com.wireguard.android` sets it, so the tunnel comes up when the TV starts and reconnects by itself. This has been tested on a real TV with WireGuard.

## One page for all of it

**Settings, What watches you, Lock down this TV** shows what is closed on this TV and what is still open, and closes what can be closed. Every state is read from the TV when the page opens. It counts only what it could read. For a switch that only the TV's own menu shows, it takes you there. Everything on it works on the TV alone.

**Stop this TV watching and reporting** is the short way. It lists what it will do and what may stop working, and changes nothing until you press **Do it**:

- Known trackers and recognition apps go off, on the ten-minute trial.
- The ad and tracker filter goes on, unless the network the TV is on filters already.
- Google's updater asks before it installs.
- Apps the TV came with lose the microphone, installing apps, notification access and usage access. Apps you installed, the big streaming apps, the part that turns speech into text, and parts the TV needs keep theirs. Accessibility is left to you, because it can be what makes a TV usable.

| On the page | What it does | What it cannot do |
|---|---|---|
| Apps that report on you | Turns off the content-recognition and usage-reporting packages in the catalog, on the ten-minute trial | A tracker the catalog does not know stays on |
| Ad and tracker filter | Sets Private DNS, checks that the TV still gets answers and still finds your assistant, and goes back if it does not | Stops known addresses only. An app with its own DNS gets around it |
| Cut off apps | Layer 2 above | Shares Android's one VPN slot with WireGuard |
| Google usage and diagnostics | Opens Google's page for it | [Android TV's settings](https://android.googlesource.com/platform/packages/apps/TvSettings/+/refs/heads/android12-release/Settings/res/xml/privacy.xml) hand this switch to Google's own page, so no other app can read or set it |
| Google's updater | Sets Android's `ota_disable_automatic_update` | [Delays updates](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android12-release/core/java/android/provider/Settings.java): a notice is shown instead of installing by itself. A maker's updater may ignore it |
| The maker's updater | Turns off the separate updater package, where an owner's public list shows it done on a real TV | The TV may still update another way |
| Network debugging | Closes the port to the whole network, and opens it again from the same page | The phone remote and the clean-up need it, and stop while it is closed. It cannot be closed while Google's home screen is off, because the TV needs it to bring that back. Once it is closed, apps you turned off no longer come back by themselves when tv-freedom is uninstalled |
| What apps may do | Takes back installing apps, accessibility, notification access, the microphone and usage access, app by app | Rights of parts the TV needs stay |

**Put everything back** returns all of it to what it was. Before each change the app writes down the old value, in its own storage and in `/data/local/tmp/tvf-lockdown` on the TV. If the app is gone, `tvf lockdown undo` does the same from a computer.

### What you watch

Content recognition (ACR) is a function of the TV. It takes samples of the picture or sound and has them matched, whatever you play. The page goes through what the TV allows, in this order:

1. **The TV's own switch.** No app can read it, so the page opens the nearest settings page and does not claim to know the answer.
2. **The recognition app**, where the maker ships one that can be turned off. Finding none proves nothing, and the page never counts it as closed.
3. **A part the TV needs.** On some TCL sets [`com.tcl.ttvs`](https://github.com/Gathin23/cleanyourtv/blob/main/tools/privacy.py) holds Samba TV's recognizer, and on some of them it also installs firmware. tv-freedom names it and leaves it on.
4. **The servers.** With the filter on, the page looks up Samba TV's, Alphonso's and Inscape's names and says which ones get no answer. On 2026-12-23 [Control D's](https://controld.com/free-dns) filter stopped the first two and AdGuard's only Alphonso's. Neither stopped Inscape. A recognizer that uses a fixed address or its own DNS gets around any filter, and [Samba's on Sony sets has been seen doing both](../blocklists/README.md).

If you do run a DNS blocker at home, the lists in layer 4 cover more names. Nothing on the page needs one.

### A filter you have already

If a DNS blocker at home, on the router or behind a VPN already does this, a filter on the TV would only take its place. So before offering one, the app asks the network for three names that only advertise or track, and for f-droid.org. When all three are refused and f-droid.org is found, the page shows the filter as **On your network** and leaves it out of the main button. A blocker that lets one of the three through is not recognized. You can still turn a filter on in Settings, What watches you.

### Names at home

With a filter set, Android asks it for every name. It does not know names that only your router or a VPN has, such as `nas.home`, so those stop working on the TV. Addresses written as numbers, such as `192.168.1.20`, are not affected. If your assistant is set up by name, the app looks the name up before and after, and turns the filter off again when it is no longer found. It cannot check names used inside other apps, and on Android 9 an answer the TV still remembers can hide the problem.

### Updates

Turning the maker's updater off is a separate choice and nothing else on the page does it. The main button only makes Google's updater ask first. Security fixes stop too, and holes found later stay open. To take a fix, turn the updater on, update, and turn it off again. An update can switch trackers back on; the page then shows them as on.

There is no guaranteed block without root:

- On many sets the updater is part of Google Play Services, which tv-freedom's TV app never turns off, because paid apps need it. It also reports to Google, and the TV cannot stop all of that.
- Android's [update policy for managed devices](https://developer.android.com/reference/android/app/admin/SystemUpdatePolicy) can postpone updates for at most 30 days, or 90 days in a freeze period, and only for an app that owns the whole device.
- Cutting an updater off (layer 2) is not offered. Updaters usually share the system's identity, and one that hands the download to Android's download service would still get it.
- The filtering DNS services do not promise to block a maker's update servers.

Updaters some sets cannot do without, such as Nvidia's, are marked `keep` and are not offered. A maker with no entry has none because no public list showed it done.

### Network debugging

tv-freedom reaches the TV's own controls through the debugging port, over the loopback address. The port itself listens on every address the TV has. Android's debugging service [can listen on one address only](https://android.googlesource.com/platform/packages/modules/adb/+/refs/heads/android12-release/daemon/main.cpp), but the property that asks for it is [not one the shell may set](https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android12-release/private/shell.te). So it is open or closed, with nothing in between. While it is open, a computer that connects for the first time has to be allowed on the TV's screen, and the page warns if a TV does not ask.
