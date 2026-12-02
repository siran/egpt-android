# egpt-android

Android app for managing [eGPT](https://github.com/siran/egpt) nodes, with a built-in notes app.
With no node paired it is a plain offline notes app.

## v0.1

- Local notes: create, edit, delete, list. Stored in app-private storage, no network needed.
- Pair one node: enter the node URL and the 8-digit code returned by `/pair` in an operator chat.
  The token is stored encrypted with a non-exportable Android Keystore key.
- Node status, chats with the node's beings (live updates over SSE), and "send note to being".
- A small `Target` interface (`target/Target.kt`) is where other destinations (web SI, on-device SI,
  peer node) will plug in. Only the eGPT node target exists today.

Notifications are optional (Node tab). They use a persistent connection from the app to your own node
(a foreground service holding the node's `/app/events` stream), so nothing goes through Google Play
services, Firebase or any third-party push service. Messages show with inline reply, can be muted per
chat, and the connection restarts after boot and after app updates. Because it is a live connection,
some phones need battery optimization turned off for reliable delivery ("Keep connected reliably").

No Google Play services or Firebase. Requires Android 8.0 (API 26) or newer.

## Node API

The app talks to the `app` limb of an eGPT node (`/app/pair`, `/app/status`, `/app/chats`, ...)
over HTTPS. There are no built-in hosts; you enter your node's URL when pairing.

## Build

Builds run on GitHub Actions (JDK 17, Gradle 8.10, AGP 8.7). Every push to `main` produces a
signed release APK as the `egpt-android-apk` artifact; pushing a `v*` tag also attaches it to a
GitHub Release. Release signing reads `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and
`KEY_PASSWORD` from repository secrets; without them the APK is unsigned.

Local build with Android SDK and Gradle installed: `gradle :app:assembleRelease`.

## License

MIT
