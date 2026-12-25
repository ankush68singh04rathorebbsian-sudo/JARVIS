# JARVIS — Android Voice & Screen Agent

JARVIS is an Android-first personal AI assistant inspired by the **observe → plan → safety-check → act** architecture of [Freefall](https://github.com/walidboulanouar/freefall) (an open-source alternative to OpenAI Skydive). It adapts the agent loop, safety gate, and accessibility screen reader natively for Android.

**Target:** Samsung Galaxy M17 5G first; Android 8.0+ (`minSdk 26`, `compileSdk/targetSdk 35`).  
**Current release line:** `0.9.0` (`versionCode = 9`).

## What's in 0.9.0

### Ultra-Cool 4-Tab Orbital HUD
- **HUD:** Animated Arc-Reactor Orbital Core (`Canvas`) that reacts to `STANDBY`, `LISTENING`, `STREAMING`, `AUTOMATING`, `CONFIRM ACTION`, and `OFFLINE` states; live network & key telemetry; quick chips; streaming output with speak/mute/copy.
- **AGENT (Freefall / Skydive Control Deck):** Switch between **`DRY RUN`** (preview only), **`GUIDE`** (explain & highlight target), and **`ACT`** (safe execution) modes; live color-coded step timeline; quick device navigation pad (`Back`, `Home`, `Recents`, `Notify`, `Quick`); emergency Stop button.
- **SETUP (Permission Readiness Center):** Live `ON_RESUME` status for Microphone, Notifications (Android 13+), Accessibility enabled & connected, Draw Over Other Apps, Battery Optimization, Speech Recognition, TTS, Internet, and Gemini API keys — with one-tap Android Settings launchers and a dedicated **Android 13–15 Restricted Settings** guide for sideloaded APKs.
- **MEMORY:** Encrypted local chat history (up to 40 turns) with search, per-message TTS playback, and clear-with-confirmation dialog.

### Core Capabilities
- **Multi-key Gemini SSE Streaming & Failover:** Up to 12 AES-256-GCM encrypted key slots (Android Keystore), ordered fallback models, live **`FETCH LIVE GEMINI MODELS`** catalog lookup, structured multi-turn `contents` (`user`/`model` roles), thread-safe `ConcurrentHashMap` cooldowns scoped per `key+model`, secret redaction, and a **Clear Cooldowns** control.
- **Floating Skydive Overlay Pill (`JarvisOverlayService`):** Optional user-granted `SYSTEM_ALERT_WINDOW` overlay with a draggable pill, quick mini-panel (`Read Screen`, `Stop Agent`, `Open JARVIS`, `Close`), **click-through glowing cyan target reticles**, and live floating safety confirmation cards.
- **Interactive Safety Gate (Fail-Closed):** High-risk actions (sending, deleting, paying, passwords, logins, dangerous shell commands) pause and request explicit **`ALLOW ONCE` / `DENY`** confirmation in-app and on the floating overlay, automatically denying after 30 seconds if unanswered.
- **Voice & Wake Word:** Push-to-talk + optional foreground `"Hey JARVIS"` microphone service with `STOP` notification button, permission re-check (Android 14+ safe), adaptive error backoff, and `OPEN APP` notification fallback.
- **Case-Insensitive App & System Command Router:** Launches installed apps (`open`/`launch`/`start`), Android Settings shortcuts (Wi-Fi, Bluetooth, Display, Sound, Battery, Accessibility, Location, Apps), navigation (`Home`, `Back`, `Recents`, `Notifications`, `Quick Settings`), and safe `https://` URLs.
- **Custom Adaptive Icon & Dark Theme:** Vector orbital arc-reactor launcher icon and dark obsidian window background.
- **Encrypted Capacitor Bridge:** `JarvisBridgePlugin` now encrypts values through `ProviderConfigStore` AES-256-GCM instead of plaintext `SharedPreferences`.

## Fixing Android "Blocked / Restricted Settings" on Sideloaded APKs

Android 13–15 restricts Accessibility access for sideloaded APKs until explicitly allowed by the user:
1. Open the **SETUP** tab in JARVIS.
2. Tap **1. OPEN APP INFO (ALLOW RESTRICTED SETTINGS)**.
3. On Android's App Info screen, tap the **⋮ menu** (top-right) → **Allow restricted settings**.
4. Return to JARVIS and tap **ENABLE** on Accessibility, Microphone, Notifications, and Draw Over Other Apps.

JARVIS never attempts to bypass OS permission dialogs or silently grant permissions.

## Build & Test

Requirements: JDK 17+, Android SDK 35, Gradle 8.8+.

```bash
gradle :app:testDebugUnitTest :app:assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## License & Attributions

MIT License. Upstream [Freefall](https://github.com/walidboulanouar/freefall) and Action Android MIT notices are retained; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and [licenses/ACTION-ANDROID-MIT.txt](licenses/ACTION-ANDROID-MIT.txt).
