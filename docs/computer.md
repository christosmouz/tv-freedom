# Using tv-freedom from a computer

You do not need this. The [TV app](../README.md#install) works on its own. The computer tool is called `tvf`. It is for people who like a command line, and it needs `adb` on the computer.

## Get it

Download `tvf` for your system from [Releases](../../../releases) and check it against `SHA256SUMS`, or build it:

```
go install github.com/christosmouz/tv-freedom/installer/cmd/tvf@latest
```

Network debugging has to be on, on the TV. [How to switch it on](../installer/README.md#before-you-start).

## Look, try, keep, undo

```
tvf audit -connect <tv address>   # look first, changes nothing
tvf plan                          # what would be turned off
tvf apply                         # turn it off, on trial
tvf confirm                       # keep it
tvf undo                          # put everything back
```

- `tvf audit` shows which apps upload data, how much, and which can use the microphone.
- `tvf lockdown undo` puts back what **Lock down this TV** changed, also when the TV app is gone.

## If the TV stays black

This can happen when tv-freedom is gone and the TV's own home screen is still off. The TV [should bring it back by itself](../README.md#to-go-back). If it does not:

```
tvf undo -connect <tv address>
```

The TV keeps the list of what was turned off, so this works for changes made on the TV too, and from any computer. USB debugging has to be on. A computer that is new to the TV has to be allowed on the TV's screen.

## Start a VPN with the TV

```
tvf vpn com.wireguard.android
```

This starts WireGuard with the TV, so the tunnel is up when the TV turns on. The tunnel has to exist and have been switched on once in the VPN app. This has been tested on a real TV.

Everything else is in [installer/README.md](../installer/README.md).
