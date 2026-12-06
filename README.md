# RapidNotify

One-tap urgent alerts to a group, built on [ntfy](https://ntfy.sh). Works on phones **without Google Play Services** (GrapheneOS, LineageOS, /e/OS, etc.).

## Download

Get the latest APK from the **[Releases page](../../releases/latest)**. It needs Android 8.0 or newer.
Allow "Install unknown apps" for the app you open it with (browser, Files, Signal, etc.).

## Features

- **Big red button.** Open the app and tap to send your pre-written emergency message to the whole group.
- **Multiple groups.** Join as many groups as you like (⚙ → Add group). Each has its own name, topic, server, your name,
  alert message, notification hiding and its own relapse tracker. With more than one group, a dropdown on the main screen switches between them.
  With a single group, the app looks the same as before.
- **Home screen widget.** A round 1×1 button that sends the alert without opening the app (Group settings → Add alert widget for this group,
  or add it from the launcher and choose a group). The widget never shows the group name, so it stays private.
- **Typed messages** to the group.
- **Your name** (per group) goes in front of every message, e.g. `Alex: URGENT - I need help now!`.
- **Respects your ringer.** Alerts are sent at high priority and play as normal notifications: they ring when the ringer is on, only vibrate in vibrate mode, and follow Do Not Disturb.
- **Silence** notifications for 15 min, 1 h, 4 h, 8 h, or until you turn them back on.
- **Hide message text** in notifications. You get a generic "New alert" and open the app to read it.
- **PIN lock** (global) for messages, Recovery, Verses and settings. Sending never needs the PIN.
- **Recovery (relapse tracker), separate for each group:**
  - Days-since counter, best streak, and progress toward the next goal.
  - Milestones at 1, 3, 7, 14, 30, 90 and 180 days, and 1 to 5 years.
  - A count of relapses after reaching each milestone. A relapse on day 4 counts under 3 days; one on day 7 counts under 7 days.
  - Log relapses for today or earlier dates, more than one per day if needed, and edit or delete entries later.
  - A calendar marks relapse days, with a count badge on days with several.
  - That group is notified automatically, at normal priority, whenever a relapse is logged, corrected or removed.
- **Verses:** collapsible sections for General, Pornography, and Substance & alcohol, plus your own custom sections.
  Paste in verses with an optional reference, and star them to keep them at the top of their section.
  (The built-in sections are empty for now; curated verses are planned.)
- **Export** all settings, each group's relapse history, verses and the last 24 hours of messages to a JSON file. The PIN is not included.
- **Reliable delivery without Google.** The app keeps its own connection to the ntfy server, reconnects after network changes, reboots and process kills, and retries alerts that couldn't be sent.

## Group setup

1. One person opens ⚙ → **Group settings** → **Create a new random topic** → **Share group settings**.
2. Everyone else enters the same server and topic in their group settings, plus their own **Your name**.
   To join another group, use ⚙ → **Add group**.
3. Accept the "Allow background delivery" prompt (battery optimization exemption) so alerts arrive while the phone is idle.

On the public ntfy.sh server, anyone who knows the topic can read and post to it, so keep the topic secret.
For a private group, [self-host ntfy](https://docs.ntfy.sh/install/) with access control and enter an access token
(`tk_...` or `user:password`) in that group's settings.

**Global settings** hold the PIN lock, backup/export, reliability options and the About section. Everything else is per group.

## Build from source

Requires JDK 17+ and the Android SDK (platform 36).

    ./gradlew assembleRelease

Release signing reads `keystore.properties` and the keystore it points to. Neither is in this repository.
Without them, Gradle produces an unsigned release APK. To make your own signing key, create a `keystore.properties` with
`storeFile`, `storePassword`, `keyAlias` and `keyPassword`.

## License

MIT. See [LICENSE](LICENSE).
