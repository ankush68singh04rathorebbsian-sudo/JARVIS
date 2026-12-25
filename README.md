# JARVIS — Android Voice & Screen Agent

JARVIS is an Android-first personal AI assistant inspired by the **observe → plan → safety-check → act** architecture of [Freefall](https://github.com/walidboulanouar/freefall) (an open-source alternative to OpenAI Skydive). It adapts the agent loop, safety gate, and accessibility screen reader natively for Android.

**Target:** Samsung Galaxy M17 5G first; Android 8.0+ (`minSdk 26`, `compileSdk/targetSdk 35`).  
**Current release line:** `1.0.0` (`versionCode = 10`).

## What's in 1.0.0

### Ultra-Cool 5-Tab Orbital HUD
- **HUD:** Animated Arc-Reactor Orbital Core (`Canvas`) that reacts to `STANDBY`, `LISTENING`, `STREAMING`, `AUTOMATING`, `CONFIRM ACTION`, and `OFFLINE` states; live network & key telemetry; quick chips; streaming output with speak/mute/copy.
- **AGENT (Freefall / Skydive Control Deck):** Switch between **`DRY RUN`** (preview only), **`GUIDE`** (explain & highlight target), and **`ACT`** (safe execution) modes; configurable **up to 1,000 agent steps** (`25` / `100` / `500` / `1000 MAX`, 30-min cap); **`ACTION_IME_ENTER`** search submit; opt-in low-RAM-safe **Vision Screenshots** (API 30+, 540px JPEG); live color-coded step timeline; quick navigation pad; emergency Stop.
- **LINKS (Private Connectors & Background Tools — zero secrets in Git!):**
  - **Background Excel (`.xlsx`) Engine (`JarvisXlsxEngine`):** Pure-Kotlin zero-bloat cell reader/editor via Storage Access Framework — edit cells in the background without opening Excel (e.g., *“in sheet abcd row 4 col 5 replace 26 with 13”*).
  - **Background Notification Reader (`JarvisNotificationListener`):** Opt-in volatile-RAM buffer to check whether Gemini, ChatGPT, WhatsApp, or other apps finished a task without opening them.
  - **Encrypted App/Tool Connectors (`JarvisConnectorStore`):** Connect Google Sheets, Microsoft Excel Graph, OpenAI/ChatGPT tools, or any HTTPS webhook / MCP endpoint — stored exclusively on-device with Android Keystore AES-256-GCM.
- **SETUP (Permission Readiness & RAM Guard Center):** Live `ON_RESUME` status for Microphone, Notifications (Android 13+), Accessibility, Notification Reader, Draw Over Other Apps, Battery Optimization, Speech Recognition, TTS, Internet, Gemini API keys, and **Android 17 `MemoryLimiter` RAM diagnostics** — with exact **One UI 6–9 / Android 13–17 Restricted Settings** instructions.
- **MEM:** Encrypted local chat history (up to 40 turns) with search, per-message TTS playback, and clear-with-confirmation dialog.

### Core Capabilities
- **Multi-key Gemini SSE Streaming & Failover:** Up to 12 AES-256-GCM encrypted key slots (Android Keystore), ordered fallback models, live **`FETCH LIVE GEMINI MODELS`** catalog lookup, structured multi-turn `contents` (`user`/`model` roles), thread-safe `ConcurrentHashMap` cooldowns scoped per `key+model`, secret redaction, and a **Clear Cooldowns** control.
- **Floating Skydive Overlay Pill (`JarvisOverlayService`):** Optional user-granted `SYSTEM_ALERT_WINDOW` overlay with a draggable pill, quick mini-panel (`Read Screen`, `Stop Agent`, `Open JARVIS`, `Close`), **click-through glowing cyan target reticles**, and live floating safety confirmation cards.
- **Interactive Safety Gate (Fail-Closed):** High-risk actions (sending, deleting, paying, passwords, logins, dangerous shell commands) pause and request explicit **`ALLOW ONCE` / `DENY`** confirmation in-app and on the floating overlay, automatically denying after 30 seconds if unanswered.
- **Voice & Wake Word:** Push-to-talk + optional foreground `"Hey JARVIS"` microphone service with `STOP` notification button, permission re-check (Android 14+ safe), adaptive error backoff, and `OPEN APP` notification fallback.
- **Case-Insensitive App & System Command Router:** Launches installed apps (`open`/`launch`/`start`), Android Settings shortcuts (Wi-Fi, Bluetooth, Display, Sound, Battery, Accessibility, Location, Apps), navigation (`Home`, `Back`, `Recents`, `Notifications`, `Quick Settings`), and safe `https://` URLs.
- **Custom Adaptive Icon & Dark Theme:** Vector orbital arc-reactor launcher icon and dark obsidian window background.
- **Encrypted Capacitor Bridge:** `JarvisBridgePlugin` now encrypts values through `ProviderConfigStore` AES-256-GCM instead of plaintext `SharedPreferences`.

## Fixing Android "Blocked / Restricted Settings" on Sideloaded APKs

Android 13–15 restricts Accessibility access for sideloaded APKs until explicitly allowed — and **hides** the unlock button until you trigger the popup first:
1. Open **Accessibility → Installed apps → JARVIS**, try toggling it ON, and dismiss the **“Restricted setting”** popup.
2. Open **Settings → Apps → JARVIS** (App Info):
   - **Samsung One UI 6/7+:** scroll to the **bottom row** → **Allow restricted settings**.
   - **Pixel / Android 13:** tap the **⋮ menu** (top-right) → **Allow restricted settings**.
3. If blocked before that on Samsung Galaxy devices, check **Settings → Security and privacy → Auto Blocker** (temporarily turn off to install/configure, then turn back on if desired).
4. Alternatively, installing from a PC via `adb install -r app-debug.apk` uses Android's developer session installer instead of browser/file-manager sideloading.
5. Return to **Accessibility → JARVIS** and switch it ON.

Note: Capacitor preserves WebView/native data across upgrades **only** when every APK shares the exact same `applicationId` (`com.jarvis.android`), has a higher `versionCode`, and is signed with the **same permanent keystore** (`JARVIS_KEYSTORE_BASE64`, etc.). See [docs/UPDATE_AND_DATA_RETENTION.md](docs/UPDATE_AND_DATA_RETENTION.md).

## Android 17 / One UI 9 & 4 GB RAM Compatibility (Galaxy M17)

- **Idle WebView Throttling:** Keeps Capacitor `BridgeActivity` intact for hybrid upgrades while pausing timers, hiding the unused view, and setting `RENDERER_PRIORITY_WAIVE` so Android 17 can reclaim Chromium memory before touching the native HUD.
- **Auto Low-RAM Guard:** Automatically detected on devices with `<= 4.5 GB` total RAM or `< 850 MB` free RAM — freezes idle orb spin animations, trims transient timeline state on `onTrimMemory()` / `onLowMemory()`, and surfaces a live RAM + **Android 17 `MemoryLimiter`** exit-reason monitor in the **SETUP** tab.
- **Android 17 Background Audio Hardening:** Stops TTS cleanly on `ON_STOP` when no foreground service is running, avoiding silent background audio failures.
- **Per-App Keystore Limit Safe:** Reuses a single cached AES-256-GCM Android Keystore key (`jarvis_provider_config_aes_v1`) across provider config, history, and the Capacitor bridge.
- **One UI 9 Auto Blocker & Restricted Settings:** Updated **SETUP** tab gives the exact trigger-first unlock flow and a direct Security & Privacy shortcut.

JARVIS never attempts to bypass OS permission dialogs or silently grant permissions.

## Build & Test

Requirements: JDK 17+, Android SDK 35, Gradle 8.8+.

```bash
gradle :app:testDebugUnitTest :app:assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## License & Attributions

MIT License. Upstream [Freefall](https://github.com/walidboulanouar/freefall) and Action Android MIT notices are retained; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and [licenses/ACTION-ANDROID-MIT.txt](licenses/ACTION-ANDROID-MIT.txt).
