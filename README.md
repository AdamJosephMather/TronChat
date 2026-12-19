# TronChat

An Android companion for a self-hosted Tron server. The app is named **Tron** and supports text and images in both directions, persistent chat history, and optional Firebase notifications. Android 8 or later; application ID `com.tron.chat`.

The midnight navy interface has pale blue message bubbles and a glowing **TRON** wordmark rendered in Bauhaus 93 Regular. Messages scroll behind the status bar under a 65% background overlay that fades to transparent below it. Connection status sits above the composer. The helmet illustration is used only for the launcher icon.

There is no permanent app connection, polling timer, foreground service, or ongoing connection notification. Firebase signals new messages; the app fetches durable history over authenticated HTTPS when opened, after sending, on a foreground push, when the status line is tapped, or when the foreground app regains a validated network connection.

The app starts with an empty server address. No hosted service, default account, Firebase project, password, certificate, or signing key is provided. You host Tron and supply your own configuration.

## Server plugin

1. Install `server/requirements.txt` into the Python environment used by your Tron server: `python -m pip install -r server/requirements.txt`.
2. Copy `server/tronchat.py` into your Tron checkout's `plugins/` directory. The harness must discover plugin `.py` files and call `harnessStartup(api)`.
3. Restart your server using its normal process manager. For a PM2 process named `tron`, use `pm2 restart tron`.
4. On first startup the plugin generates a random password at `<tron-checkout>/state/tronchat/password.txt`. Keep it private and enter it in the app's connection settings.

The default listener is `0.0.0.0:8766`. `TRONCHAT_HOST` and `TRONCHAT_PORT` override it. All devices holding the password share one private conversation.

### HTTPS

For direct HTTPS, create private `<tron-checkout>/state/tronchat/tls.json`:

```json
{
  "cert_file": "/private/path/to/fullchain.pem",
  "key_file": "/private/path/to/private-key.pem"
}
```

Alternatively set both `TRONCHAT_TLS_CERT` and `TRONCHAT_TLS_KEY`. TLS 1.2 or later is required. Certificate files are checked every minute and renewed files are reloaded for new connections. You are responsible for certificate issuance and renewal. Invalid or incomplete configured TLS prevents startup instead of falling back to HTTP.

HTTPS can use port `8766`; it is not restricted to `443`. Configure your own DNS, router and firewall, and use the certificate's hostname, for example `https://your-server.example:8766`.

An HTTPS reverse proxy is another option. Bind the plugin to `127.0.0.1` when the proxy is on the same machine. Example Caddy configuration:

```caddy
chat.example.com {
    reverse_proxy 127.0.0.1:8766
}
```

Without TLS configuration, the plugin serves HTTP. Use that only on a trusted local network, such as `http://<server-LAN-IP>:8766` or `http://10.0.2.2:8766` from the emulator. The app requires confirmation because HTTP sends the password and messages without encryption. A TLS packet-header error generally means an HTTPS URL reached an HTTP listener.

## Build the app

Open this folder in Android Studio, or use JDK 21 and Android SDK 36. Set `JAVA_HOME` and `ANDROID_HOME` for your machine, or configure the SDK using a private `local.properties` file. Then run the included wrapper:

```sh
./gradlew :app:assembleDebug
```

On Windows use `gradlew.bat`. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. It builds without Firebase configuration; open/send/manual refresh work, while background alerts require Firebase.

For a signed release, copy `release-signing.properties.example` to the ignored `release-signing.properties`, supply your own key path/passwords, and run `./gradlew :app:assembleRelease`. Preserve the private signing key to install updates over an existing installation. Debug and release signatures differ. APKs and build outputs are ignored: they may contain deployment-specific Android Firebase configuration and are not published with this source tree.

## Optional Firebase

1. Create your own Firebase project, register Android package `com.tron.chat`, and enable Cloud Messaging HTTP v1.
2. Download its Android `google-services.json` to `app/google-services.json` and rebuild. This file is ignored by Git. The build extracts the required resource values; the Google Services Gradle plugin is not needed.
3. Generate a server service-account JSON in Firebase Console → Project settings → Service accounts. Install it privately at `<tron-checkout>/state/tronchat/firebase-service-account.json`, or set `TRONCHAT_FIREBASE_CREDENTIALS` to its private path. Never put the server credential in the Android app.
4. Restart Tron. For PM2 environment changes, use `--update-env`. Connect the app; it registers its device token with the authenticated endpoint.
5. Allow Android notification permission and verify delivery on your phone.

The plugin sends a high-priority notification with a generic title/body and message ID. Android displays background alerts; the app handles foreground refresh. Passwords and chat content are not sent in push payloads. Images and long messages are retrieved through authenticated HTTPS because FCM payloads are limited to 4 KB.

Missed, reordered or collapsed pushes do not erase server history: refreshes fetch messages in ID order after the last stored cursor. Force-stopping the app prevents notifications until reopened. Disconnecting in settings unregisters the device and deletes its Firebase token. Google Play services maintains the shared FCM transport; Tron runs no background polling fallback.

References: [Firebase Android setup](https://firebase.google.com/docs/cloud-messaging/android/get-started), [FCM HTTP v1](https://firebase.google.com/docs/cloud-messaging/send/v1-api).

## Images and storage

The + button opens the image picker and becomes X while an image is attached/loading. X removes or cancels it and restores +. Images are resized and encoded as JPEG, capped at 8 MB, and validated with Pillow. Animated images send their first frame. Failed sends retain the current draft and reuse its message ID on retry. Stalled requests get up to three attempts, with a 32-second per-attempt budget plus an image upload allowance, within the overall request deadline.

Passwords are encrypted with Android Keystore. Credential operations are serialized; a successfully unlocked password is reused only in process memory until its encrypted record changes or the app disconnects. Reconnecting can replace an unreadable saved password without clearing same-server history. The phone caches the newest 500 messages in app-private storage; backup/transfer is disabled. Server history, images and device registrations stay in private `state/tronchat/`. Removing the app or clearing storage removes local data. To rotate the server password, replace `password.txt` with a new random value of at least 24 characters, restart Tron, and reconnect devices.

## Plugin and API contract

The harness supplies `api.insert_plugin_msg(name, content)` to enqueue model input and `api.on_state_change(callback)` for `idle`, `thinking`, and `running` transitions.

Text uses `api.insert_plugin_msg("tronchat", text)`. Images use the Telegram-style `{ "text": caption, "image": local_path }` contract. Model-facing methods are `tronchat.say(text)` and `tronchat.send_photo(path, caption=None)`, returning `sent` after durable storage. The harness should track required user replies through `say()` as it does for Telegram.

Every route requires `Authorization: Bearer <password>`; credentials are never accepted in query strings.

| Route | Purpose |
| --- | --- |
| `GET /v1/status` | Protocol, model state, TLS and Firebase status |
| `GET /v1/messages?after=<id>&wait=0` | Ordered history, pages of 100 |
| `POST /v1/messages` | `text`, optional base64 `image`, UUID `client_id` |
| `GET /v1/media/<opaque-id>.jpg` | Retrieve an image |
| `POST /v1/devices` | Register a Firebase `token` |
| `POST /v1/devices/unregister` | Remove that device `token` |

IDs survive restarts. The app drains immediate history pages then stops. Optional server long polling is available for other clients but unused by the Android app.

## Checks

```sh
./gradlew :app:testDebugUnitTest :app:lintRelease
python -m pip install -r server/requirements-dev.txt
python -m pytest server/tests -q
```

With an emulator/device, run `./gradlew :app:connectedDebugAndroidTest`. Server tests use isolated state and do not contact the model or Firebase. One integration test is skipped unless Tron's `context` module is importable. Device tests cover push-triggered refresh, no idle/background polling, catch-up on reopening, and image cancellation/removal. Test real Firebase delivery on your own device/project/network.

## Private files

`.gitignore` excludes Firebase configurations, server credentials, signing properties/keys, TLS files, local SDK paths, environment files, state, logs, databases and build outputs. Keep deployment configuration private and inspect changes before publishing. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for artwork/type notes.
