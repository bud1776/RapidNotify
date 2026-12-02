# RapidNotify

One-tap urgent alerts to a group, built on [ntfy](https://ntfy.sh). Works on phones **without Google Play Services** (GrapheneOS, LineageOS, /e/OS, etc.).

## Download

Get the latest APK from the **[Releases page](../../releases/latest)**. It needs Android 8.0 or newer.
Allow "Install unknown apps" for the app you open it with (browser, Files, Signal, etc.).

## Features

- **Big red button.** Open the app and tap to send your pre-written emergency message to the whole group at urgent priority.
- **Home screen widget.** A single 1×1 button that sends the alert without opening the app.
- **Typed messages** to the group.
- **Your name** goes in front of every message, e.g. `Alex: URGENT - I need help now!`.
- **Silence** notifications for 15 min, 1 h, 4 h, 8 h, or until you turn them back on. Messages still arrive, but without sound.
- **Hide message text** in notifications. You get a generic "New alert" and open the app to read it.
- **PIN lock** for viewing messages, the relapse tracker and settings. Sending never needs the PIN.
- **Relapse tracker:**
  - Shows a days-since counter.
  - Log a relapse for today or an earlier date, and edit or delete entries later.
  - A calendar marks relapse days.
  - The group is notified automatically, at normal priority, whenever a relapse is logged, corrected or removed.
- **Export** all settings, relapse dates and the last 24 hours of messages to a JSON file. The PIN is not included.
- **Reliable delivery without Google.** The app keeps its own connection to the ntfy server, reconnects after network changes, reboots and process kills, and retries alerts that couldn't be sent.

## Group setup

1. One person opens Settings → **Create a new random topic** → **Share group settings**.
2. Everyone else enters the same server and topic in Settings, plus their own **Your name**.
3. Accept the "Allow background delivery" prompt (battery optimization exemption) so alerts arrive while the phone is idle.

On the public ntfy.sh server, anyone who knows the topic can read and post to it, so keep the topic secret.
For a private group, [self-host ntfy](https://docs.ntfy.sh/install/) with access control and enter an access token
(`tk_...` or `user:password`) in Settings.

## Build from source

Requires JDK 17+ and the Android SDK (platform 36).

    ./gradlew assembleRelease

Release signing reads `keystore.properties` and the keystore it points to. Neither is in this repository.
Without them, Gradle produces an unsigned release APK. To make your own signing key, create a `keystore.properties` with
`storeFile`, `storePassword`, `keyAlias` and `keyPassword`.

## License

MIT. See [LICENSE](LICENSE).
