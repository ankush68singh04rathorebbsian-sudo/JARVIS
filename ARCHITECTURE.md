# JARVIS Android Architecture

## Direction

JARVIS is an Android-native reimplementation inspired by Freefall's separation of observation, planning, safety checks and execution. The desktop source is not treated as a drop-in runtime: Android APIs, lifecycle rules and permission boundaries are different.

## Current foundation (0.1.0)

- **Presentation:** Jetpack Compose HUD-style shell.
- **Provider:** small HTTPS client for Gemini generateContent.
- **Secrets:** API key encrypted with AES-GCM; encryption key held by Android Keystore.
- **Offline behavior:** UI shell and local status remain available without a network connection. Cloud answers require connectivity.
- **Execution:** no cross-app action executor is enabled in this milestone.

## Planned boundaries

1. **Input / observation:** explicit user prompt, later opt-in microphone and MediaProjection capture.
2. **Planner:** provider-independent request/response contract; model output is treated as untrusted data.
3. **Policy gate:** validate every proposed action against an allowlist; require confirmation for sensitive or irreversible actions.
4. **Android adapters:** AccessibilityService for user-enabled UI interaction; Android intents for supported system actions.
5. **State and recovery:** bounded task state, cancellation, timeouts, audit events without secrets, and safe failure behavior.
6. **HUD:** lifecycle-aware overlay only after the user grants Android's overlay permission.

## Non-negotiable constraints

- No hidden permission grants or permission bypasses.
- No API keys in Git, logs, crash reports, or analytics.
- No autonomous sending, deleting, purchasing, payments, credential entry, or other sensitive action without clear user confirmation.
- Offline mode must remain useful and must not pretend cloud functions work offline.
- Provider quotas and rate limits must be respected; key rotation is not a quota-bypass feature.
