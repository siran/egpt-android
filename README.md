# egpt-android

Android app for managing [eGPT](https://github.com/siran/egpt) nodes, with a built-in notes app.
With no node paired it is a plain offline notes app.

## Install

1. Download the APK from https://app.wildnloyal.org (latest candidate) or https://app.wildnloyal.org/stable (stable).
2. Allow installs from your browser when Android asks, then open the APK.
3. Open the app and pair: enter your node's URL and the 8-digit code from `/pair` in an operator chat.

Requires Android 8.0 (API 26) or newer. Without a node the app still works as an offline notes app.

## What it is

A native shell around your node's web UI (`/app/ui/`), plus the parts that need Android:

- Notes: local, offline-first, synced with the home node (see Notes below). With no node paired it is a plain notes app.
- Pairing: enter the node URL and the 8-digit code returned by `/pair` in an operator chat. The token is stored
  encrypted with a non-exportable Android Keystore key.
- Share target: shared text, links and files can go to a being; text and links can also become a note. Links are cleaned of tracking
  parameters and redirect wrappers, and every shared link is logged in the Links tab (a daily note, `links-YYYY-MM-DD`). A share into a chat opens it at once, and the chat page shows and uploads it.
- Microphone for the web UI, granted only to the paired node's own origin.
- A small `Target` interface (`target/Target.kt`) is where other destinations can plug in. Only the eGPT node target exists today.

Notifications are optional (Settings tab). They use a persistent connection from the app to your own node
(a foreground service holding the node's `/app/events` stream), so nothing goes through Google Play
services, Firebase or any third-party push service. Messages show with inline reply, can be muted per
chat, and the connection restarts after boot and after app updates. Because it is a live connection,
some phones need battery optimization turned off for reliable delivery ("Keep connected reliably").

No Google Play services or Firebase.

## Node API

The app talks to the `app` limb of an eGPT node (`/app/pair`, `/app/status`, `/app/chats`, ...)
over HTTPS. There are no built-in hosts; you enter your node's URL when pairing.

## Build

Builds run on GitHub Actions (JDK 17, Gradle 8.10.2, AGP 8.7.3). Pull requests, and pushes to `mer/**` and `n/**`
branches, run the unit tests and a debug build; those branches also open their own PR. Every push to `main`, every `v*`
tag and every manual run of the `build` workflow builds the release APK and uploads it as the `egpt-android-apk`
artifact (with `latest.json`). Pushing a `v*` tag also creates a GitHub Release with both files.
The APK is signed when `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD` are set as repository
secrets; without them it is unsigned.

Local build with Android SDK and Gradle installed: `gradle :app:assembleRelease`.

## Releasing

Every build gets a new, higher versionCode (the CI run number plus one), so any build installs over any earlier one
and keeps the data. Updates are published to the nodes as `latest.json` with two channels,
`{ "stable": {versionName, versionCode, file}, "candidate": {...} }` (the old flat shape means stable).

1. Bump the version in `app/build.gradle.kts`, push to `main`, and wait for the green run.
2. Tag the release `vX.Y.Z` (for example `git tag v0.7.0 && git push origin v0.7.0`).
3. Publish the APK from the run as the **candidate** on the nodes. The app only installs a candidate when the
   user taps "Try new version", with a warning.
4. When the operator confirms the candidate opens and works, promote it to **stable**. "Check for update" installs stable only.
5. If a release is broken: run the `build` workflow with `workflow_dispatch` and `ref` set to the last good tag
   (for example `v0.6.5`). It rebuilds that code with a new, higher versionCode, so it installs over the broken
   version and keeps notes and pairings. Publish it as stable.

The app records crashes. A crash screen shows the trace on the next launch, and two identical startup crashes in a
row start safe mode (notes and the node tab with diagnostics, no web view or network probes) until "Try full mode".

## Notes

Notes live on the nodes as markdown files and sync with the home node (`/app/notes`). The app keeps a local copy,
works offline, and syncs on open, shortly after each edit, when the home node answers again, and when the node
reports `notes_changed`. If both sides changed a note, the node keeps both and the app shows the conflict copy.

## Attribution

History is not rewritten. `ef3588d` and `d2f7b8a` (plugin tabs), made on Dani's node HER, carry An as author by mistake and are Dani's. There may be others.

## License

MIT. See [LICENSE](LICENSE).
