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
