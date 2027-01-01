# Cerbère

Android app for a **Somfy Protect** alarm (Home Alarm, Home Alarm Advanced). Part of the personal
app suite (Synchrotron, Griffonote, Ecoutify, Météorite): same look, same update flow. UI in French.

## What it does

- **Three states, one tap**: Désactivée, Mode nuit, Activée — in the app and in the home-screen
  widget "les trois têtes", where the logo's three dogs are the three buttons and the active one
  lights up in its color.
- **Night mode is never forgotten**: while the alarm is armed or in night mode, a notification
  stays (put back if swiped away) with a "Désactiver" button, and every time the phone is unlocked a full-screen prompt asks to disarm (needs "display
  over other apps"; without it the prompt comes as a notification). It can be turned off in Settings. The prompt can
  be paused for 30 min, 1 h or 2 h while using the phone in the evening; the pause ends when night mode does.
- **Says what set the alarm off**: intrusion, smoke or SOS, with the sensor's name and the time, as a notification
  on the phone's alarm volume and a banner on the alarm page. "Tester la notification" in Settings.
- **Live**: changes made anywhere (keypad, Somfy's app, another phone) show within a second.

- **Night mode webhooks**: Settings → Webhooks du mode nuit holds two URLs, called when night mode is turned on, and
  when it is left (disarmed or fully armed), only for a change made from Cerbère (app, widget, unlock prompt,
  notification button), once Somfy accepted it. The keypad, a badge or Somfy's own app never call them.

## Cameras tab

A second tab lists the cameras of the camera bridge (`bridge/` in this repo, see its README; image `ghcr.io/krustylebot/cerbere-bridge`) (cameras, clip history, live view). The bridge is reached
through the Cloudflare tunnel protected by a service token: `CF-Access-Client-Id` / `CF-Access-Client-Secret` go on
every request, plus the bridge's HTTP Basic login. Settings → Caméras holds those four values and the bridge URL
(Keystore-encrypted); camera credentials stay on the bridge. Clips play straight from the server (MP4, Range) and the
live view is the bridge's fragmented MP4 stream, always `stream=main` (full quality, never a silent switch to `sub`),
both through Media3/ExoPlayer with small buffers. Pinch to zoom, camera button saves the frame to Pictures/Cerbere, mic button talks through the camera's speaker
(WebSocket `/api/cameras/{id}/talk`, PCM 16-bit mono 16 kHz, `camera/Talk.kt`). Once the picture is there, the live view
reads `/api/cameras/{id}/controls` and shows what the camera has: light on/off, pan/tilt arrows (move while pressed),
the default position (set here, go back to it, automatic return and its delay) and auto-tracking when the bridge can
switch it (`camera/LiveControls.kt`, POST `/api/cameras/{id}/{ptz|light|guard|track}`). A live view stops by itself after
5 minutes, with a button to resume. The clock icon opens the cameras' journal (`GET /api/journal`): who watched, talked,
moved a camera or switched something, and the health alerts. API (`camera/BridgeApi.kt`, reference in the bridge's
README): `GET /api/cameras`, `/api/cameras/{id}/events`, `/media/<path>` (Range), `/api/cameras/{id}/live.mp4?stream=main|sub`.

## Guest mode

A switch on the login screen and in Settings (`GuestMode.kt`), for someone who only needs the cameras: no Somfy account,
so no alarm page, no background service and no notification; the widget and the car tiles are disabled. What is left is
the live view with pan/tilt, "back to the default position", light and talk, without clips or motion sensor. The app only
hides the rest: the bridge refuses it to its guest login (`BRIDGE_GUEST_USERNAME`, see its README), which is the login
to type on that phone. "Tester la connexion" says which kind of login it is. Give that phone its own Cloudflare service
token, so it can be revoked alone.

## In the car (Android Auto)

Cerbère also shows up in Android Auto as a media app with two tiles, **DÉPART** (orange) and **ARRIVÉE**
(green). A tap calls a webhook you set in Settings → Android Auto (URL, GET or POST + JSON body, test
button), typically a Homey Flow that arms the alarm, checks and closes the garage door, etc. It does **not**
go through the Somfy API. The tile subtitle shows the last result (`14:32:07 — OK (200)`).

- Android Auto only admits approved app categories, none of which is "a button that calls a URL", so the app
  presents itself as a media app whose two "tracks" are the actions (`car/CarMediaService`).
- The URLs open the garage, so they are stored encrypted (Keystore), apart from the Somfy login. HTTPS only.
- Rules that keep it working: never request audio focus, never reach `STATE_PLAYING` (so Spotify keeps
  playing and the steering-wheel keys stay with it), no media notification; items are `FLAG_PLAYABLE`
  (browsable ones get prefetched and would fire by themselves); feedback goes through `STATE_ERROR`, the
  only channel Android Auto reads without opening a "now playing" screen that never ends; the manifest
  metadata uses `android:resource`, never `android:value` (the app would be invisible).
- Android Auto needs "Unknown sources" in its developer settings for an app installed outside the Play
  Store; that setting resets when Android Auto updates. After changing discovery metadata, uninstall,
  reinstall, force-stop Android Auto and reconnect. The desktop head unit emulator tests the grid.

## How it talks to Somfy

There is no public Somfy Protect API: Cerbère uses the one of Somfy's own app, reverse-engineered by
the community and proven live by the Homey app (`KrustyLeBot/zigbidouillehomeyapp`, see its
`app/lib/somfy-*.js` and `FINDINGS.md`). It can break if Somfy changes it.

- OAuth2 password grant on `sso.myfox.io` with the official app's client id; tokens kept and
  refreshed, the password grant only runs at login or when the refresh token is dead, and never
  twice within 10 minutes.
- `GET /v3/site/{id}` reads `security_level` (`disarmed`, `partial` = night mode, `armed`);
  `PUT /v3/site/{id}/security` writes it with the body field **`status`**.
- `wss://websocket.myfox.io/events/websocket?token=…` pushes `security.level.change`; a foreground
  service keeps it open (ping every 15 s, reconnect backoff 5 s → 1 min, token refresh on
  `websocket.error.token`). A read every 15 minutes is the safety net.
- Pacing: reads younger than 20 s are served from memory, a 429/503 stops every call for the delay
  Somfy asks (30 s to 15 min), calls are serialized.

- The same socket pushes `alarm.trespass` and `alarm.panic` (`device_id`, `device_type`), `alarm.domestic.fire`
  (`devices` list), `alarm.end` and `alarm.domestic.fire.end`; names come from `GET /v3/site/{id}/device`
  (`somfy/Trigger.kt`). Payloads taken from Minims/SomfyProtect2MQTT, not yet seen live here.

**Which account**: each pushed message lists the profiles it is for. `security.level.change` includes `guest`,
the `alarm.*` samples do not (owner, admin, custom, family, neighbor). So a guest account can arm and disarm but
most likely never hears that the alarm went off: use an **owner** account in Cerbère.
Email, password and tokens are encrypted with an Android Keystore key and never leave the phone
except to Somfy.

## Code

```
app/src/main/java/app/cerbere/
  car/        CarMediaService (Android Auto tiles), Webhooks (store, HTTP sender)
  somfy/      SomfyApi (HTTP, tokens, pacing), SomfyJson (parsing, unit-tested), AlarmRepository (state)
  service/    GuardService (websocket + poll + unlock), Notifications, Reminder, ActionReceiver, BootReceiver
  widget/     AlarmWidget (RemoteViews)
  ui/         Login, Home, Settings, ReminderActivity, theme
  suite/      the suite kit, copied from Synchrotron (updates, banners, settings cards, dialogs)
  security/   Vault (Keystore-encrypted login)
```

## Builds and updates

Every push to `main` builds a signed release APK and publishes it as the rolling `latest` release
(`cerbere.apk`, "Cerbère build N"). The app checks it on open and installs it from a banner. See
[docs/RELEASE.md](docs/RELEASE.md) for the signing key. The build refuses to run without the key:
there is no unsigned or debug release.
