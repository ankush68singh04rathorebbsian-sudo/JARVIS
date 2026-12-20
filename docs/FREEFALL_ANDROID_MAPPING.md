# Freefall → Android mapping

Upstream reference: [walidboulanouar/freefall](https://github.com/walidboulanouar/freefall), MIT licensed.

Freefall is a desktop voice-and-screen agent. Its central product idea is the agent loop and the separation between provider, observation, planning, safety, and execution. Its desktop/macOS implementation cannot be directly installed on Android.

| Freefall concept | JARVIS Android direction | Repository status |
|---|---|---|
| Multi-provider/model brain | Gemini gateway with editable key/model priority and failover | Implemented for text requests |
| Voice input | Android push-to-talk / SpeechRecognizer | Planned |
| Live screen context | MediaProjection with consent | Planned |
| Computer-use actions | Android intents + user-enabled AccessibilityService | Planned |
| Safety gate | Allowlist, validation, confirmation and stop control | Architecture specified; implementation pending |
| Task and event loop | Foreground task service, cancellation, recovery | Planned |
| Local/offline mode | Local shell and explicit offline status | Basic shell implemented |

JARVIS does not copy the upstream macOS app, Swift UI, or platform-specific executor. It is a native Android implementation inspired by the upstream architecture and retains the upstream MIT license notice.
