# tv-freedom

**A home screen without ads for Android TV and Google TV.** It also turns off the preinstalled apps that advertise or track you, and makes your phone the remote. It runs on the TV itself and needs no computer, no account and no root.

![The tv-freedom home screen: a greeting, the clock, a row of favorites and the rest of the apps](docs/screenshots/home.png)

<!-- At a release, the button can point at the file itself: releases/download/vVERSION/tv-freedom-VERSION.apk. /releases/latest finds nothing while every release is a pre-release. -->
<table>
<tr>
<td width="50%"><a href="../../releases"><img src="docs/images/download-for-tv.svg" alt="Download for TV" width="280"></a><br><sub>Take the file that ends in <code>.apk</code> from the newest version.</sub></td>
<td width="50%"><b>You can always go back.</b> Nothing is deleted. Apps are turned off on a ten-minute trial, and unless you press Keep, the TV turns them back on.</td>
</tr>
</table>

> **Alpha.** It has been tried on one real TV and on Google's TV emulator. Please read the [known limits](#known-limits) first.

## Does it work on my TV?

Look in the TV's settings, under System, About.

| Your TV | Will it run? |
|---|---|
| Android TV or Google TV, Android 8 or newer | It is made for these. Most of them have not been tried yet |
| The same, with Android 14 or newer | Made for these too. Google's own home screen always stays on, because owners report crashes without it |
| Fire TV | Not tried |
| Samsung, LG, Vizio, Roku | No, these do not run Android. The [block lists](blocklists/README.md) for your network may still help |

[What was tried, and where](docs/features.md#what-was-tried).

## Install

1. **Get the file onto the TV.** Open this page with a downloader app on the TV, or copy the file to a USB stick and open it with a file manager app.
2. **Open the file and choose Install.** Android may first ask you to allow installs from the app you opened it with.
3. **Open tv-freedom and scan the square with your phone.** You set the TV up from there, and the phone is your remote afterwards. The TV's own remote works too, and every page can be skipped.
4. **Connect to the TV.** Setup opens the right pages and tells you what to press. This part needs the TV's own remote, once:
   - Press OK on the TV's build number seven times.
   - Turn on USB debugging. Some brands call it network debugging.
   - When the TV asks, tick **Always allow**, then choose **Allow**.
5. **Clean up.** Setup ends with what can be turned off. Try your apps for a few minutes, then keep it, or do nothing and it is undone. You can do this later too, on the TV or on the phone.

Step 4 lets tv-freedom use the Home button and turn apps off. It also lets computers on your home network ask to connect to the TV. Android normally asks on the TV's screen before it lets a new one in. [What that means, and how to close it](docs/blocking.md#network-debugging).

Prefer a computer? There is [a tool for that](docs/computer.md).

## What it does

**Your phone is the remote.** Scan the square, and a web page opens. There is nothing to install on the phone. Swipe on one large surface, and type on the phone when the TV wants text, also in YouTube's search. The TV's settings and the clean-up are there too. It can also turn the TV on, unless your TV goes fully to sleep.

<p>
<img src="docs/screenshots/remote-phone.png" alt="The phone remote: one large surface with what is playing, and the main buttons under it" width="32%">
<img src="docs/screenshots/remote-keyboard.png" alt="Typing on the TV from the phone" width="32%">
<img src="docs/screenshots/remote-settings.png" alt="The TV's settings on the phone" width="32%">
</p>

There is also an [optional app for Android phones](phone/README.md). It adds the phone's volume buttons, sharing, and the microphone for your own assistant. With any other Android TV or Google TV it is a plain remote, and that TV needs nothing installed. The app has only been tried on an emulator so far. [Get the phone app](../../releases/tag/phone).

**See what watches you, and close it.** One page shows what reports on you, what is closed and what is still open. For a switch that only the TV's own menu shows, it takes you there.

| Everything that watches you, in one place | What can go, and what may stop, before anything changes |
|---|---|
| <img src="docs/images/settings.png" alt="Settings, What watches you: Clean up this TV, What is off, Block ads and trackers, What you watch, Cut off apps, Lock down this TV" width="400"> | <img src="docs/images/clean-up.png" alt="Clean up this TV, saying that 2 apps can go and 5 more stay on unless you choose them" width="400"> |

**Something stopped working?** Press **What is off**, then **Something stopped working**, and say what. It names the app that is most likely behind it, and one press turns that on again.

**Screensavers that follow the sky outside.** There are eight. Three follow the hour and, once you pick your town, the weather there. One shows your own photos.

![Four of the screensavers: Sea at sunset, Mountains in the morning, Silk, and Sky at night](docs/screenshots/screensavers.png)

**And also**
- Apps straight from their makers, with one press and a check of who signed them.
- Six backgrounds, settings pages in color, light or dark, and larger text.
- Your apps in any order. Hold OK on one, then move it with the arrows.
- Your choice of what the YouTube, Netflix or Settings button on the TV's own remote opens.
- Ads and trackers blocked in other apps, and apps cut off from the internet.
- Your own server at home: Jellyfin, Immich, Home Assistant and many more.

[Everything it does](docs/features.md).

**Why it asks for accessibility access:** to notice the remote's buttons and which app is in front, so that Home opens tv-freedom. It cannot read the screen through this access, and it keeps no record of what you press. [More about this](docs/features.md#accessibility-access).

There are no ads and no analytics. [Every connection the app makes](core/README.md#what-leaves-the-tv) is listed.

## To go back

1. On the tv-freedom home screen press the gear, then **What watches you**, **Lock down this TV**, **Put everything back**.
2. Uninstall tv-freedom.
3. Turn USB debugging off.

**Uninstalled it first?** The TV turns every app that tv-freedom turned off back on by itself. On an Android 12 emulator that took about half a minute, and it can take up to about 75 seconds. It has not been measured on a real TV.

This only works with debugging on and the TV's question answered: some TVs ask again after a restart, and Lock down can close debugging. If the apps stay off, install tv-freedom again and press Put everything back.

**If the screen stays black,** there are two ways out:

- From a computer, run [`tvf undo`](docs/computer.md#if-the-tv-stays-black).
- If you can still open Android's settings, go to Apps, find the TV's own home screen in the list of all apps, and choose **Enable**.

## Known limits

- **It does not stop all tracking.** Some of it is built into the TV, and some trackers are not on our list. [How it works](docs/blocking.md).
- **Only turning apps off is on a trial.** Other changes, such as the ad filter, stay until you press Put everything back. Apps you cut off from the internet stay cut off until you change that yourself.
- **Some TVs ask again after every restart** whether tv-freedom is allowed. Until you answer, the phone remote cannot press buttons and the clean-up cannot run. On these TVs Google's home screen stays on.
- **Some TVs cannot finish step 4 alone.** TVs that only offer the newer "Wireless debugging" with a pairing code are not covered yet.
- **Some TVs go fully to sleep.** Then only their own remote turns them on.
- **The list of apps to turn off comes from other TV owners.** We have not tried all of it. That is why every run is a trial.
- **The phone remote is not encrypted.** It is a plain web page on your home network. Use it on a network you trust.
- **The phone app has only been tried on an emulator.**

## Tell us how it went on your TV

This helps more than anything else, also when something broke.

1. In tv-freedom press the gear, then **This TV**, **What's on this TV**. It shows an address. Open it on your phone.
2. Read the list. It holds the TV's model and the apps it came with, and no account, address or serial number.
3. [Open a TV report](../../issues/new/choose) and say what you turned off and whether everything still works. You need a free GitHub account.

Code and additions to the list are welcome too, see [CONTRIBUTING.md](CONTRIBUTING.md).

## Credits

The package catalog draws on lists published by [CleanYourTV](https://github.com/Gathin23/cleanyourtv), [dumbtv](https://github.com/humblemuzzu/dumbtv) and [Universal Android Debloater Next Generation](https://github.com/Universal-Debloater-Alliance/universal-android-debloater-next-generation). Blocklist sources are in [blocklists/README.md](blocklists/README.md). On-TV debugging uses [dadb](https://github.com/mobile-dev-inc/dadb). Weather data is by [Open-Meteo](https://open-meteo.com/).

## License

GPL-3.0, see [LICENSE](LICENSE). Third-party notices are in [NOTICE](NOTICE).
