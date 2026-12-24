# tv-freedom remote

An Android app that turns a phone into the TV's remote. It works with two kinds of TV:

- **A TV with tv-freedom.** The app shows the TV's own remote, the same page a browser gets, and adds what a browser cannot do.
- **Any other Android TV or Google TV.** Nothing has to be installed on the TV. The app speaks the same language as Google's own remote app.

One list holds both. A TV that offers both is listed once, and its tv-freedom remote is used.

## First use

1. Open the app. It looks for TVs on your Wi-Fi and shows their names.
2. Tap your TV.
3. Type the code of six. On a TV with tv-freedom it is in Settings, Phones and server, Phone remote. Any other TV shows it on its screen by itself.

From then on the app connects by itself. If your TV does not show up, tap "Type the TV's address".

## On every TV

- **The big surface.** Swipe to move: one flick is one step, a slow drag steps with your finger. Tap anywhere for OK, hold for a long press.
- **Keys.** Back, Home, Play, volume with mute, power. The phone's own volume buttons change the TV's volume while the app is open.
- **Keyboard.** It comes up when the TV asks for text.
- **Vibration.** A light tick with every press. It can be turned off.

## On a TV with tv-freedom

Everything the TV's page has, and whatever it gains later, see [Phone remote](../core/README.md#phone-remote). The app adds:

- **The microphone.** Hold the assistant's microphone button while you talk.
- **Share.** Pick the app in another app's Share menu to send a link, a photo or a video to the TV.
- **App icons.** Hold an app and add it to the phone's home screen. One tap there starts it on the TV.

## On any other TV

Eight well-known apps are offered. The TV does not say which apps it has, so if one is missing, the app tells you after it tried. It cannot show the TV's screen or move a pointer. The TV does not offer that to a phone.

## Privacy

No ads, no account, no analytics. The app adds no server of its own: it talks to your TV, on your own network. The TV's page may show pictures or play a video from the web, as it does in a browser.

- **A TV with tv-freedom** is reached over plain HTTP, as the page is in a browser, so use it on a network you trust. Before the app hands over its key it asks the TV to prove that it is the one you paired with.
- **Any other TV** is reached over an encrypted connection, and the app checks each time that it is the same TV.

Keys are stored encrypted and left out of backups. Only the paired TV's own page can talk to the app. Any other link opens in your browser.

It asks Android for network access, vibration and the microphone. The microphone is asked for the first time you use it.

## Build

Needs JDK 17 and the Android SDK (compileSdk 34).

```
./gradlew :app:testDebugUnitTest   # everything, against a pretend TV, with no phone and no TV
./gradlew :app:assembleRelease
```

The tests also draw every screen, light and dark, to `app/build/shots`. Add `-Pshots=/some/folder` to put them elsewhere. A release build is signed the same way as the TV app, see `core/README.md`.

## Source layout

| Folder | What is in it |
|---|---|
| `protocol/` | Android TV Remote version 2: pairing, keys, text, volume, links. Most of it comes from Libremote, see `NOTICE` |
| `tv/` | Finding TVs and remembering them. `Tv`, what any TV can do, and `AndroidTv`, the one that speaks Google's protocol. `Door`, the way in to a TV with tv-freedom. `Vault`, where keys are kept |
| `web/` | The TV's own page: the view, the bridge between page and app, the microphone, reading aloud |
| `ui/` | The screens |
| `Finger.kt` | How a finger on the surface becomes steps, the same as on the page |
| `AppModel.kt` | What the app does, without a screen |
