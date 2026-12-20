# TV assistant protocol (draft)

How a TV running tv-freedom talks to a voice assistant backend. Any backend that speaks it would work: Home Assistant, a local model, a cloud model, or something you wrote.

> **Not implemented.** This is a design draft of where the voice link is heading. What the app does today is simpler and is described in [core/README.md](../core/README.md#connecting-your-own-assistant): one HTTP request per turn, keys the owner sets from the phone remote, and no per-action permissions yet.

## Principles

- **The TV dials out.** The TV opens a WebSocket to the backend. Nothing listens on the TV for this protocol.
- **The owner holds the keys.** Every action type needs a permission the TV owner granted to that backend: allow, ask, or deny. The TV enforces it, not the backend.
- **Everything is logged.** Every audio capture and every action shows in the TV's Privacy screen.
- **Audio only flows while the button is held.** The remote's microphone reaches the TV app only during a button press; the protocol has no way to request audio otherwise.

## Transport

- WebSocket, `wss://` or `ws://` on a trusted network (LAN, WireGuard).
- `Authorization: Bearer <token>` in the handshake. The token is set on the TV when the owner adds the backend.
- JSON text frames for messages, binary frames for audio.

## TV → backend

| Type | Fields | When |
|---|---|---|
| `hello` | `protocol`, `device` {model, android}, `capabilities` [], `permissions` {action: allow/ask/deny}, `apps` [{package, label}], `now_playing` | On connect |
| `audio.start` | `turn`, `format` {codec: "pcm_s16le", rate: 16000, channels: 1} | Button pressed |
| binary frames | raw audio for the current turn | While held |
| `audio.end` | `turn`, `reason` (released, silence, timeout) | Button released |
| `text` | `turn`, `text` | Typed request (keyboard, web remote) |
| `event` | `name` (app_opened, playback, wake, sleep), `data` | State changes |
| `action.result` | `id`, `ok`, `error` | After each action |

## Backend → TV

| Type | Fields | Effect on the TV |
|---|---|---|
| `transcript` | `turn`, `text`, `final` | Live text in the voice panel |
| `status` | `turn`, `text` | One step line in the panel ("Searching Jellyfin") |
| `reply` | `turn`, `text`, `speech` (optional audio URL or inline) | Shows and optionally speaks the answer |
| `action` | `id`, `type`, `args` | Does something (below), subject to permissions |
| `ask` | `id`, `text`, `options` [] | Confirm card; answer comes back as `action.result` |
| `notify` | `text`, `level` (toast, card) | Proactive notification |

### Action types

| Type | Args | Permission |
|---|---|---|
| `launch_app` | `package` | launch_apps |
| `open_url` | `url` | launch_apps |
| `play_media` | `uri` (deep link), `package` | play_media |
| `search_in_app` | `package`, `query` | launch_apps |
| `key` | `key` (dpad_up, back, home, play_pause, ...) | key_input |
| `type_text` | `text` | type_text |
| `volume` | `level` or `delta`, `mute` | key_input |
| `power` | `state` (sleep) | key_input |
| `install_app` | `package` (from a configured repo) | install_apps |
| `toast` / `card` | `text`, `image` | notifications |

## Example turn

```
TV  → {"type":"audio.start","turn":"t1","format":{"codec":"pcm_s16le","rate":16000,"channels":1}}
TV  → <binary audio...>
TV  → {"type":"audio.end","turn":"t1","reason":"released"}
BE  → {"type":"transcript","turn":"t1","text":"play the next episode of severance","final":true}
BE  → {"type":"status","turn":"t1","text":"Searching Jellyfin"}
BE  → {"type":"action","id":"a1","type":"play_media","args":{"package":"org.jellyfin.androidtv","uri":"jellyfin://items/abc123"}}
TV  → {"type":"action.result","id":"a1","ok":true}
BE  → {"type":"reply","turn":"t1","text":"Playing Severance, season 2 episode 5."}
```

## Open questions

- Opus audio frames to cut bandwidth over slow links.
- Streaming TTS audio over the socket versus a URL.
- Backend-initiated sessions when the TV is asleep (probably: not allowed).
