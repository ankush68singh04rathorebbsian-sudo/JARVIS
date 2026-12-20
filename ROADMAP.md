# JARVIS Roadmap

Status reflects code in this repository, not aspirational UI labels.

## Foundation — 0.6.0
- [x] Native Kotlin / Compose project.
- [x] HUD-style command and output screen.
- [x] Encrypted provider configuration with Android Keystore.
- [x] Multiple API-key slots, per-key enable/disable.
- [x] Ordered, customizable Gemini model selection.
- [x] Independent key and model failover switches.
- [x] Per-key/per-model quota cooldown setting.
- [x] Unit tests for key rotation and model fallback.
- [ ] Physical-device verification on Samsung Galaxy M17 5G.

## Agent capabilities
- [ ] Provider/model catalog refresh from official API and compatibility check.
- [x] Encrypted local conversation history with in-app delete control.
- [x] Push-to-talk voice input with explicit microphone permission.
- [x] Opt-in Hey JARVIS phrase listener via a visible microphone foreground service.
- [x] Allowlisted app opening and Android Settings / Wi-Fi / Bluetooth settings commands.
- [x] Voice Back / Home / Notifications commands through optional navigation service.
- [x] Text-to-speech output (system voice).
- [ ] Screen capture through MediaProjection consent.
- [x] AccessibilityService with clear enablement status and navigation-only allowlist (Home, Back, Notifications); no screen-content access.
- [ ] Observe → plan → policy-check → execute loop.
- [ ] User confirmation for irreversible or sensitive actions.
- [ ] Foreground task service, cancellation, timeout, and recovery.
- [ ] HUD overlay with explicit overlay permission.
- [ ] Battery/thermal-aware throttling and diagnostics.

## Platform constraints

Android may restrict background microphone access, screen capture, overlays, and accessibility operations. Each capability must use supported Android APIs and explicit user consent. No app can promise unrestricted control of Android.
