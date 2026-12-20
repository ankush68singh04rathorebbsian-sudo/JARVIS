# JARVIS — Android voice and screen assistant

JARVIS is an Android-first personal assistant inspired by the observe → plan → safety-check → act architecture of [Freefall](https://github.com/walidboulanouar/freefall). It is an independent Kotlin/Android implementation, not an official Freefall port.

**Target:** Samsung Galaxy M17 5G first; Android 8.0+ baseline.  
**Current release line:** 0.7.0. The working vertical slice includes the native HUD shell, encrypted multi-key configuration, Gemini text requests, configurable key/model failover, push-to-talk, opt-in wake-word listening, installed-app launches and Android text-to-speech. Screen capture and arbitrary cross-app UI automation are not included in this release.

## What works now

- Native Kotlin + Jetpack Compose app.
- Add and remove multiple Gemini API keys (up to 12 slots); enable or disable each slot.
- Keys and provider settings encrypted at rest with AES-GCM and Android Keystore.
- Configurable preferred Gemini model and ordered model fallback list.
- Independent switches for API-key failover and model failover.
- Configurable per-key/per-model cooldown after HTTP 429.
- Automatic key rotation on authentication and quota/rate-limit errors.
- Model fallback on model-not-found, unsupported-model, and provider-unavailable responses.
- Route status shown in the app (model, key label, and attempt count); secrets are never displayed in full.
- Push-to-talk speech input through Android speech recognition (microphone permission required).
- Optional “Hey JARVIS” listener using a visible microphone foreground service. Say “Hey JARVIS”, then your command, or say both together.
- Voice commands to open installed apps by their launcher name, plus Android Settings, Wi-Fi and Bluetooth settings.
- Voice navigation commands for Back, Home and Notifications when the optional navigation AccessibilityService is enabled.\n- Explicit tap-to-speak response output through Android TextToSpeech.\n- Optional AccessibilityService navigation controls for Home, Back and Notifications. The service cannot retrieve screen content, tap UI elements, or type.
- Recent conversation history stored encrypted with Android Keystore and a user-accessible clear control.\n- Offline app shell; Gemini requests correctly require internet.

## Failover behavior

For each request JARVIS tries the preferred model first, then the configured model priority list. Within a model, it tries enabled keys in order. HTTP 401/403 temporarily marks a key unavailable; HTTP 429 cools down that key for that model and moves to the next key. If the model itself is unavailable (for example, a model-specific 404 or service 503), JARVIS moves to the next configured model.

The cooldown is scoped to a key+model pair so a key can still be tried against a different model if the provider's quota is model-specific. Cooldown state is held in the running app process; restarting the app clears the in-memory cooldown timer.

**Important:** Multiple keys from the same Google Cloud project may share quota. Switching keys does not guarantee more capacity and is not a quota bypass. JARVIS respects provider responses and reports when every configured route fails.

## Build

Requirements: JDK 17, Android SDK 35, Gradle 8.9.

```bash
gradle :app:testDebugUnitTest :app:assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

GitHub Actions runs unit tests and builds a debug APK on pushes, pull requests, and manual dispatch. Download `jarvis-debug-apk` from the workflow run's Artifacts section.

## Configure

1. Install and open JARVIS.
2. Open **Provider & Failover Settings**.
3. Add your Gemini API keys one by one. Give each a label and toggle it on/off as needed.
4. Enter model IDs one per line, in priority order. Set the preferred model to one of those IDs.
5. Toggle key failover and model failover independently. Set the 429 cooldown (10 seconds to 24 hours).
6. Save, then submit a prompt.

Default model IDs are editable and may vary by API access, account, region, and retirement schedule. Confirm current availability in Google's official [Gemini model documentation](https://ai.google.dev/gemini-api/docs/models).

**Never commit API keys.** Add them only inside the app. Do not send them in issues, screenshots, commits, or chat messages.

## Android permissions and safety boundaries

Wake-word listening requires microphone permission and runs only after the user explicitly enables it; Android shows a persistent foreground-service notification. It uses the device's configured Android speech-recognition provider, so it is not guaranteed offline and may increase battery use. Voice app launches use Android's launcher app list. Android can block launching another app while JARVIS is backgrounded; use the OPEN APP action in the JARVIS notification, or reopen JARVIS and repeat the command. Screen reading/capture requires MediaProjection consent; overlays require the overlay permission. JARVIS will not silently grant or bypass these system controls. Sending messages, deleting data, purchases, payments, credential entry, and other sensitive actions must require clear confirmation.

## Architecture and project notes

- [ARCHITECTURE.md](ARCHITECTURE.md)
- [ROADMAP.md](ROADMAP.md)
- [docs/FAILOVER_DESIGN.md](docs/FAILOVER_DESIGN.md)
- [docs/FREEFALL_ANDROID_MAPPING.md](docs/FREEFALL_ANDROID_MAPPING.md)
- [SECURITY.md](SECURITY.md)

## License

MIT. The upstream Freefall MIT notice is retained. JARVIS's Android implementation is maintained independently.


## Safe app updates and Capacitor

JARVIS keeps its native Android application identity (`com.jarvis.android`) while Capacitor is used as the hybrid web/native integration layer. The existing Compose HUD, native voice services, encrypted provider settings and conversation history remain native components; the Capacitor web assets are kept separate from secret storage.

For an APK update to retain app-private data, all of the following must remain true:

- Install the update over the existing app; do not uninstall first or clear JARVIS storage.
- Keep `applicationId = "com.jarvis.android"`.
- Sign every distributed update with the exact same signing certificate as the installed app.
- Keep the existing Android Keystore aliases and encrypted preference formats stable.

The GitHub Actions workflow supports a persistent signing key through repository Actions secrets:

- `JARVIS_KEYSTORE_BASE64`: base64-encoded JKS/PKCS12 keystore file.
- `JARVIS_KEYSTORE_PASSWORD`
- `JARVIS_KEY_ALIAS`
- `JARVIS_KEY_PASSWORD`

Without these secrets, CI still builds a development APK using the runner's debug key, but GitHub-hosted runners are disposable. Such APKs are **not guaranteed to be installable as in-place updates** of APKs from earlier runs. Configure the same stable keystore before distributing repeat updates. A newly created signing key cannot replace the signing key of an already-installed app; Android will reject the update if the certificates differ.

Capacitor/WebView preferences can survive ordinary in-place APK updates when the app identity and signature remain unchanged. They are not a backup system: uninstalling or clearing app data removes them. Never put Gemini API keys in WebView `localStorage` or the Capacitor bridge's ordinary preference store. Gemini keys remain in JARVIS's existing AES-GCM + Android Keystore storage.

**Important limitation:** Android Keystore keys are device-bound. An in-place app update preserves them, but uninstalling the app, clearing its data, or moving its encrypted preferences to another device can make existing encrypted data unrecoverable. Export/restore across devices requires a separate, explicitly designed migration flow.
