# Blocklists

Names of the servers smart TVs send viewing data, ad requests and usage reports to, one file per brand. They are for the TVs tv-freedom cannot change from the inside (Samsung, LG, Vizio, Roku) and as a second layer for the ones it can.

A list is the weakest tool there is: a maker can move to new servers and the list is out of date. On Android TV, Google TV and Fire TV use the stronger tools first. See [docs/blocking.md](../docs/blocking.md).

## Files

| File | Covers |
|---|---|
| `samsung.txt`, `lg.txt`, `vizio.txt`, `roku.txt` | Not Android. A list and the menu switch are all there is |
| `firetv.txt`, `googletv.txt`, `sony.txt`, `hisense.txt`, `philips.txt`, `xiaomi.txt`, `panasonic.txt` | Android based, or partly |
| `measurement.txt` | Viewing-measurement companies used by several makers |
| `all.txt` | Everything above in one file |
| `allow.txt` | Names that must stay reachable, or updates, sign-in, the clock or streaming break |

One name per line. Block the name and everything under it. Each brand file starts with the menu switch that turns content recognition off on that brand, where one is documented.

## How to use them

Point a DNS blocker on your network at the file for your TV (Pi-hole, AdGuard Home, a router with blocklist support), and add `allow.txt` to its allow list.

A DNS blocker only works if the TV asks it. Studies found many TVs ask Google's DNS servers directly whatever the network tells them, and one found Sony's Samba client using encrypted DNS and a fixed address. To close that:

- redirect all port 53 traffic from the TV to your blocker (a NAT rule on the router),
- block port 853 and known DNS-over-HTTPS resolvers for the TV,
- for Sony, also block 216.183.117.80 at the router.

## Where the names come from

Every name in these files is present in at least one of these lists.

- hagezi DNS blocklists, GPL-3.0: https://github.com/hagezi/dns-blocklists
- Perflyst PiHoleBlocklist, MIT, Copyright (c) Perflyst: https://github.com/Perflyst/PiHoleBlocklist
- AdGuard DNS filter, GPL-3.0: https://github.com/AdguardTeam/AdGuardSDNSFilter

Which names are content recognition, and which menu switches work, follows two studies:

- Anselmi et al., IMC 2024: https://arxiv.org/abs/2409.06203
- "Watching the Watchers", PoPETs 2027: https://github.com/IlgarNEU/Watching-the-Watchers. Its own blocklist is CC BY-NC-ND, so it is linked here, not copied. It lists one name these files leave out for that reason: Fire TV's content-recognition endpoint.

## Limits

- These lists have not been tested on real Samsung, LG, Vizio or Roku TVs. Reports are welcome.
- The lists disagree in places. Perflyst leaves `acr0.samsungcloudsolution.com` unblocked after a breakage report; these files follow Perflyst.
- Whole-domain blocks that are known to break things (`lgtvsdp.com`, `hismarttv.com` update hosts) are left out on purpose.
