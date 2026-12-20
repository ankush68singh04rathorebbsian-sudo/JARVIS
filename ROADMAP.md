# Roadmap

This is an implementation tracker, not a claim that planned features already work.

## Foundation
- [x] Native Android / Kotlin / Compose project.
- [x] Dark HUD-style starting screen.
- [x] Encrypted Gemini key storage using Android Keystore.
- [x] Gemini text request path with visible errors.
- [x] Offline shell and honest cloud-status messaging.
- [ ] Build verification on a physical Samsung Galaxy M17 5G.

## Next milestones
- [ ] Provider interface separated from the UI; configurable model selection.
- [ ] Conversation history with local-only storage and clear/delete controls.
- [ ] Explicit microphone permission and push-to-talk voice input.
- [ ] Screen capture using MediaProjection consent flow.
- [ ] Accessibility service with visible enablement state, action allowlist, cancellation and confirmation gate.
- [ ] Local task/event store and recovery handling.
- [ ] Thermal and battery-aware workload throttling using supported Android APIs.
- [ ] HUD overlay, only after explicit overlay permission.
- [ ] Automated tests for secret storage, provider parsing, policy checks and offline behavior.

## Device and platform realities

Android may restrict background microphone use, overlays, screen capture, and accessibility operations. Each capability will be implemented through the supported Android API and explicit user consent. No app can promise unrestricted control of the operating system.
