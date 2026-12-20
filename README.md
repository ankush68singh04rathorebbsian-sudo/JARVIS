# JARVIS — Android voice and screen assistant

JARVIS is a native-first Android assistant with a registered Capacitor runtime and an adapted [Action Android](https://github.com/Manishkumarsingh41/action-android) observe → plan → safety-check → act core.

**Target:** Samsung Galaxy M17 5G first; Android 8.0+ baseline.  
**Application ID:** `com.jarvis.android` (keep stable for in-place updates).  
**Integration build line:** 0.8.0.

## Current implementation

- Native Kotlin + Jetpack Compose HUD hosted by a Capacitor `BridgeActivity`; bundled web assets initialize the registered `JarvisBridge` plugin.
- Existing Gemini multi-key gateway and AES-GCM + Android Keystore encrypted provider configuration are retained. Gemini keys are not copied to WebView storage.
- Configurable Gemini model priority, independent key/model failover, and per-key/model cooldown after HTTP 429.
- Gemini `streamGenerateContent` SSE transport: response deltas appear in the HUD as they arrive and Android TextToSpeech queues speech in approximately 10-word chunks (or at sentence boundaries). A failover route clears partial output before starting the next route.
- Optional “Hey JARVIS” foreground microphone service. App launch commands are executed by the service even when the HUD Activity is not open; Android may still block background activity launches, in which case use the notification/open-app affordance or repeat with JARVIS visible.
- Launch installed apps by launcher label, plus Android Settings, Wi-Fi and Bluetooth settings; Back, Home and Notifications voice commands.
- Adapted Action Android core: incremental command parser, screen element model, screen reader, instant command grammar, planner loop and safety gate.
- JARVIS accessibility adapter can read visible accessibility labels and perform supported tap, long-press, swipe, scroll, text-entry and app-open actions after the user explicitly enables the service.
- Password field values are excluded from screen reading and password-field typing is blocked.
- Agent defaults to Dry Run in the screen-task planner. Act mode is explicitly started by the user; high-risk commands that need confirmation fail closed because a dedicated confirmation UI is not yet implemented.
- Recent conversation history remains encrypted locally and can be cleared from the app.

## Screen automation setup

1. Open JARVIS and enable **Screen Automation** from the Android Accessibility settings.
2. Keep the task within the currently visible app and describe the intended result clearly.
3. Use **PLAN CURRENT SCREEN TASK** first. Dry Run does not tap or type.
4. Use **RUN SAFE SCREEN TASK** only when you want low-risk actions to be performed. Sensitive operations (send, submit, delete, purchase, payment, credentials, etc.) are refused until an explicit confirmation interface is implemented.
5. Disable the Accessibility service in Android Settings whenever you do not need screen automation.

The current JARVIS adapter uses accessibility text and element IDs. It does not provide screenshot vision in this integration slice; image-only controls or apps with poor accessibility labels may not be actionable. Do not use it for unattended operation.

## Streaming behavior

JARVIS uses Gemini's server-sent-event streaming endpoint. Each text delta is appended to the output immediately. Speech is queued in short chunks (around ten completed words) so the device begins speaking before the full response is generated. This is true incremental output, not simulated typing after a complete response.

## Gemini failover

For each request JARVIS tries the preferred model first, then the configured model priority list. Within a model, it tries enabled keys in order. HTTP 401/403 temporarily marks a key unavailable; HTTP 429 cools down that key for that model and moves to the next key. If the model itself is unavailable (for example, a model-specific 404 or service 503), JARVIS moves to the next configured model.

Multiple keys from the same Google Cloud project may share quota. Switching keys does not guarantee more capacity and is not a quota bypass. JARVIS respects provider responses and reports when every configured route fails.

## Build

Requirements: JDK 17, Android SDK 35, Gradle 8.9.

```bash
gradle :app:testDebugUnitTest :app:assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions runs the unit tests and packages a debug APK.

## Data retention and signing

For in-place APK updates, all of the following must remain true:

- Install the update over the existing app; do not uninstall or clear app data.
- Keep `applicationId = "com.jarvis.android"`.
- Sign every update with the exact same signing certificate as the installed app.
- Keep Android Keystore aliases and encrypted preference formats stable.

GitHub Actions supports a persistent signing key through repository secrets:

- `JARVIS_KEYSTORE_BASE64`
- `JARVIS_KEYSTORE_PASSWORD`
- `JARVIS_KEY_ALIAS`
- `JARVIS_KEY_PASSWORD`

Without the matching existing signing key, a CI APK is not guaranteed to install over an earlier build. A newly created key cannot replace the signing certificate of an installed app. Do not install a build until its signature is verified against the APK already on the device.

Android Keystore keys are device-bound. An in-place update preserves them, but uninstalling the app or clearing app data may make encrypted keys/history unrecoverable. WebView storage is not a backup system. Gemini API keys remain in the native encrypted store and must never be moved to WebView `localStorage`.

## Permissions and privacy

Wake-word listening requires microphone permission and runs only after explicit user enablement with a persistent foreground notification. The device speech-recognition provider may require network access and can use battery.

Screen automation requires the user to enable JARVIS in Android Accessibility settings. The service reads visible accessibility labels for the active screen only when a task is run. Password values are not read. High-risk operations fail closed; review every task and keep the service disabled when not in use.

## Upstream attribution

The Action Android core files are adapted under the MIT license. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and [licenses/ACTION-ANDROID-MIT.txt](licenses/ACTION-ANDROID-MIT.txt).

## Project docs

- [ARCHITECTURE.md](ARCHITECTURE.md)
- [ROADMAP.md](ROADMAP.md)
- [docs/FAILOVER_DESIGN.md](docs/FAILOVER_DESIGN.md)
- [docs/FREEFALL_ANDROID_MAPPING.md](docs/FREEFALL_ANDROID_MAPPING.md)
- [docs/UPDATE_AND_DATA_RETENTION.md](docs/UPDATE_AND_DATA_RETENTION.md)
