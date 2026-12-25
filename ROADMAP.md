# JARVIS Roadmap

Status reflects code actually implemented in this repository.

## Completed — 0.9.0
- [x] Native Kotlin / Jetpack Compose 4-tab Orbital HUD (`HUD`, `AGENT`, `SETUP`, `MEMORY`).
- [x] Custom vector adaptive launcher icon & dark obsidian Android theme.
- [x] Encrypted multi-key provider configuration (AES-256-GCM via Android Keystore) + encrypted Capacitor bridge.
- [x] Structured multi-turn Gemini SSE streaming + live word-chunked TTS playback.
- [x] Thread-safe key/model failover, live model catalog fetcher, cooldown tracking & manual clear.
- [x] Action Android / Freefall-style screen automation (`DRY_RUN`, `GUIDE`, `ACT`) with live step timeline.
- [x] Interactive fail-closed Safety Gate confirmation (`ALLOW ONCE` / `DENY` with 30s timeout).
- [x] Optional floating draggable HUD pill & click-through glowing target reticle overlay (`SYSTEM_ALERT_WINDOW`).
- [x] Permission Readiness & Diagnostics Center with `ON_RESUME` refresh, `POST_NOTIFICATIONS` runtime prompt, and Android 13–15 Restricted Settings guide.
- [x] Case-insensitive voice command router, Settings shortcuts, safe `https://` URLs, and wake-word `STOP` action.
- [x] Deterministic unit tests for failover, cooldown expiry, secret redaction, command parsing, and Action core safety.

## Next Steps
- [ ] Physical-device verification on Samsung Galaxy M17 5G (One UI battery/mic/overlay tuning).
- [ ] Persistent signing keystore secrets in GitHub Actions for seamless in-place APK upgrades.
- [ ] Optional `MediaProjection` visual screenshot context for vision-grounded agent steps.
- [ ] Local/offline wake-word engine (replacing continuous cloud `SpeechRecognizer` polling to save battery & eliminate chimes).
- [ ] Persistent cooldown storage across process restarts.
- [ ] Full confirmation overlay styling customization and per-app privacy allowlist.
