# Everything tv-freedom does

The short version is on the [front page](../README.md). How each part works inside is in [core/README.md](../core/README.md).

- [Setup](#setup)
- [Home screen](#home-screen)
- [Settings](#settings)
- [Screensavers](#screensavers)
- [Lock down this TV](#lock-down-this-tv)
- [Clean-up](#clean-up)
- [Privacy](#privacy)
- [Apps](#apps)
- [Phone remote](#phone-remote)
- [Phone app for Android](#phone-app-for-android)
- [Buttons on the TV's own remote](#buttons-on-the-tvs-own-remote)
- [Accessibility access](#accessibility-access)
- [If you run your own things](#if-you-run-your-own-things)
- [What was tried](#what-was-tried)

## Setup

<img src="screenshots/setup-phone.png" alt="Setting the TV up from the phone: picking a look" width="260">

Scan the square on the TV and do the choosing on the phone. The TV changes as you tap: its look, your name, your apps, and what to turn off. When you are done, the same page turns into the remote.

- The TV's own remote works at every step, and you can switch between the two.
- Some things are only possible with the TV's own remote: unlocking developer options, turning on USB debugging, and answering Android's questions. The phone shows what to press.
- Every page can be skipped. Run setup again is in Settings, This TV, and starts from what you have chosen.

## Home screen

![The tv-freedom home screen: a greeting, the clock, a row of favorites and the rest of the apps](screenshots/home.png)

- A greeting, the clock, your favorites, then your other apps. No ads and no recommendation rows.
- The Home button on your remote opens it.
- **Any order.** Hold OK on an app, move it with the arrows, and press OK to put it down. Moving it up into the first row makes it a favorite. Apps can be put in order on the phone as well.
- Input switcher, weather, and your name in the greeting.
- One line at the top tells you when something needs you, for example when apps are still off that should be on again.

## Settings

![Settings, Appearance: background, settings pages, text size, apps per row, clock and color glow](images/appearance.png)

Five groups, on the TV and on a paired phone:

- **Appearance.** Six backgrounds, settings pages in color, light, dark or by time of day, larger text, how many apps stand in a row, the clock, the greeting, the weather and the screensaver.
- **Your apps.** Get apps, favorites and hidden apps, and updates.
- **What watches you.** Clean up, what is off, the ad filter, apps without internet, and Lock down this TV.
- **This TV.** Restart, clear temporary files, speed test, the extra buttons on the remote, and Android's own settings.
- **Phones and server.** The phone remote, your assistant, and what you host at home.

## Screensavers

![Four of the screensavers: Sea at sunset, Mountains in the morning, Silk, and Sky at night](screenshots/screensavers.png)

- Eight to choose from: Sky, Mountains, Sea, Rain on the window, Silk, Numerals, Your photos and Ambient.
- Sky, Mountains and Sea follow the hour. Once you pick your town, they follow the weather there too, with the sun and the moon where they really are.
- Your photos come from your own [Immich](https://immich.app) server, or from your phone.
- The time and the weather can be switched off.
- When something plays, a card shows it. OK plays or pauses, left and right skip, and the screensaver stays.

## Lock down this TV

| See what watches you | Know what changes before it does |
|---|---|
| <img src="screenshots/lockdown.png" alt="Lock down this TV, listing what is closed and what is open" width="400"> | <img src="screenshots/review.png" alt="What it does and what may stop working, with Do it and Not now" width="400"> |

- One page that shows what watches and reports on this TV, what is closed and what is still open.
- One press closes what can be closed. You see what it does and what may stop working first.
- One press puts it all back. Apps you cut off from the internet stay cut off until you change that yourself.
- It covers content recognition (ACR), usage reporting, ads and trackers, updates, and which apps may use the microphone.
- It counts only what it could read. For a switch that only the TV's own menu shows, it takes you there.

Where each part stops is in [How tv-freedom stops a TV reporting what you watch](blocking.md).

## Clean-up

- Turns off the preinstalled apps that advertise, track what you watch, or report home. They are switched off, never deleted.
- **A look first.** You see what can go and what may stop working before anything changes. Apps that do something you may use stay on, unless you choose them yourself.
- A ten-minute trial every time, undone by the TV itself unless you keep it. If the TV restarts in between, the trial ends and tv-freedom puts everything back as soon as it can reach the TV's debugging service again.
- The app reads back from the TV what is really off, and says so when the TV refused.
- **What is off** lists what tv-freedom turned off, with the date. Press one to turn it on again.
- **What stopped working?** A fault can show up days later. Say what stopped, such as casting or a button on the remote, and it names the likely app.
- An update of the TV can turn apps on again. The gear on Home then shows a dot.
- All of it works from the phone as well. Android's own question, whether tv-freedom may do this, can only be answered on the TV.

| What can go | On the phone, while the trial runs |
|---|---|
| ![Clean up this TV, saying that 2 apps can go and 5 more stay on unless you choose them](images/clean-up.png) | <img src="screenshots/remote-trial.png" alt="Does everything still work? Ten minutes left, with four things to try" width="260"> |

**If you uninstall tv-freedom,** the TV turns every app that tv-freedom turned off back on. A small check on the TV looks whether tv-freedom is still installed, every 20 seconds while Google's home screen is off and every minute otherwise. On an Android 12 emulator the apps were back in about half a minute, and it can take up to about 75 seconds. It has not been measured on a real TV.

This only works with debugging on and the TV's question answered: some TVs ask again after a restart, and Lock down can close debugging. The app says so when the apps would not come back. To be sure, press **Put everything back** before you uninstall.

**Google's home screen** is a special case, because without it and without tv-freedom the TV would have nothing to show.

- It can only go once the Home button is seen to open tv-freedom, and once the TV has let tv-freedom in again after a restart without asking.
- If tv-freedom keeps crashing, the TV turns Google's home screen on again and opens it by itself.
- It also comes back if the TV starts asking for permission again.
- From Android 14 it always stays on. Owners report TVs that crash over and over without it.

**The list**

- It holds known packages, across TCL, Sony, Xiaomi, Philips, Hisense, Skyworth, Sharp, Panasonic, Fire TV and more. The names come from lists TV owners published. This project has not tested them all.

How many packages the list lets each tool turn off:

| | Packages |
|---|---|
| The TV app: standard, optional and the makers' updaters | 476 |
| The [computer tool](computer.md), which can also turn off Google's own services | 483 |

Only the ones that are on your TV are shown. The optional ones stay on unless you pick them, and a maker's updater is a separate choice in Lock down this TV.

## Privacy

- Block known ad and tracking addresses for the whole TV with one switch (Private DNS, Android 9 and up). An app that uses its own name server gets around it. If your network does it already, the app says so and leaves it alone.
- Cut an app off from the internet entirely. A few parts of the system share one identity and cannot be cut off one at a time. This uses Android's one VPN slot, so it does not work while another VPN is connected.
- Start WireGuard with the TV, so the tunnel is up when the TV turns on. This one is set [from a computer](computer.md#start-a-vpn-with-the-tv).
- See which apps upload data, how much, and which can use the microphone, with `tvf audit` [from a computer](computer.md).

## Apps

![Get apps: categories on the left, apps with their icons and sizes on the right](screenshots/apps.png)

- One press installs an app straight from its makers, checked against the maker's signature.
- Apps that only an app store has, such as Netflix, Prime Video, Disney+ and Spotify, open their page in the store on the TV.
- **Updates** looks for newer versions of what you got here, and of tv-freedom itself, also while they are marked as pre-releases. Versions up to 0.2.1 do not find those.
- Browse by category, or search. The open-source TV apps on F-Droid are in the same place.
- **Your own sources.** Add an F-Droid repository, or a project on GitHub, GitLab or Codeberg. You see who signs an app before it installs, and from then on only that signer can update it. [Details](../core/README.md#apps).

## Phone remote

A web page the TV serves. Scan the square on the TV and it opens. Nothing to install on the phone. The phone has to be on the same network as the TV.

<p>
<img src="screenshots/remote-phone.png" alt="The phone remote: one large surface with what is playing, and the main buttons" width="260">
<img src="screenshots/remote-keyboard.png" alt="Typing on the TV from the phone" width="260">
<img src="screenshots/remote-apps.png" alt="The TV's apps on the phone" width="260">
</p>

- **One large surface.** Swipe to move, tap anywhere for OK, and hold for a long press.
- **The TV's settings and the clean-up,** in the same five groups as on the TV.
- **Keyboard.** It opens on the phone when the TV wants text, in any app that asks Android for a keyboard, and in YouTube's search. It types in any language. While a phone types, the TV's own keyboard stays out of the way. A press on the TV's own remote brings it back.
- **What is playing,** with its picture, a bar to move along, and ten seconds back or on.
- **Turn the TV on and off.** While a phone is paired, the TV sleeps more lightly so that it still hears the phone. That uses a little more power, and **Turn on from the phone** on the TV's Phone remote page switches it off. Some TVs go fully to sleep anyway. Then only their own remote wakes them, and the page says so.
- **Apps.** Open, find, install and remove them. Hold one for its card, or carry it to another place to change the order on the TV.
- **Pointer,** for web pages and apps made for a mouse.
- **See the TV** live on the phone. Some TVs keep the video itself out of the picture: menus and apps show, the film stays black. For YouTube the phone then plays the same video in step.
- **Turn off after** a time you pick, up to 90 minutes.
- Send a link, a photo or a video to the TV. On an iPhone, Send to TV can sit in the Share menu.

The page is plain HTTP, so use it on a network you trust. A phone has to scan the square or type the code on the TV once, and **Forget all phones** on the TV ends that for all of them.

## Phone app for Android

<img src="screenshots/remote-settings.png" alt="The TV's settings on the phone" width="260">

The web page above is all you need. The [phone app](../phone/README.md) is optional, for Android 8 or newer.

- **With tv-freedom on the TV** it shows the same remote. It adds the phone's volume buttons, the microphone for your own assistant, and sharing links, photos and videos to the TV from any app.
- **With any other Android TV or Google TV** it is a plain remote, and nothing has to be installed on the TV.
- It has only been tried on an emulator, not yet with a real phone and TV.

Get `phone-remote.apk` from the [phone release](../../../releases/tag/phone).

## Buttons on the TV's own remote

In Settings, This TV, **Buttons on the remote**, press a button on the TV's own remote and pick what it opens: any app on the TV, the TV's settings, or nothing new, which leaves the button to the TV.

- Buttons Android knows by name, such as YouTube, Netflix or Settings, open the matching app on this TV without being set.
- A choice can be forgotten, and the button goes back to how it was.
- The arrows, OK, Back, Home, the numbers, power, volume, search, the microphone, and play and pause always do what they say. They cannot be changed.
- It needs **Take control of this TV** from setup.

## Accessibility access

**Take control of this TV** switches on an Android accessibility service called "Home button opens tv-freedom".

- **Why.** Some TVs keep the Home button for their own home screen. This service notices the press and opens tv-freedom. It also opens what you chose for other buttons.
- **What Android tells it.** Which buttons are pressed on the remote, and which app comes to the front. The name of the app in front is passed to phones you have paired, so the phone remote can follow along, and to your own assistant if you gave it a key. It is not written down.
- **What it does not do.** It is set up without the right to read what is on the screen. It keeps no record of what you press, only the choices you make for buttons.
- **To switch it off.** Turn it off in Android's accessibility settings, and the Home button goes back to the TV. It stays off until you go through **Take control of this TV** again.

The live screen on the phone remote does not use this service. It goes over the TV's debugging link, and only for a phone you have paired.

## If you run your own things

- **Your services** opens what you host at home, such as Jellyfin, Immich or Home Assistant, in its app or in a browser. It is empty until you add something. [Details](../core/README.md#your-services).
- **Apps for your server.** Get apps has a heading for them, with players for Jellyfin, Plex and Emby, music, live TV, security cameras, smart home, remote desktop and more. Some of them we checked by signature but have not opened on a TV.
- **Your assistant** connects an AI agent you run yourself. The microphone button then opens it, it can answer in its own voice, and it can drive the TV. None is built in. [Details](../core/README.md#voice).

Nothing here needs a server, a router setting or an account. There is no analytics. [What leaves the TV](../core/README.md#what-leaves-the-tv) lists every connection the app makes.

## What was tried

| Where | What |
|---|---|
| One real TV | The app in general, and WireGuard starting with the TV |
| Google TV emulator | The app in general. The one-press lock down has only been run in full here |
| Android 12 emulator | How long the apps take to come back after an uninstall |
| Emulator only | The phone app |
| Reported by owners | Nothing yet. [Yours can be the first](../README.md#tell-us-how-it-went-on-your-tv) |
