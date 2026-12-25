# Action Android → JARVIS integration mapping

Upstream reference: [Manishkumarsingh41/action-android](https://github.com/Manishkumarsingh41/action-android), MIT licensed. Attribution and the upstream MIT license are retained in THIRD_PARTY_NOTICES.md and licenses/ACTION-ANDROID-MIT.txt.

| Action Android concept | JARVIS adaptation | Status |
|---|---|---|
| Agent loop | actioncore/Agent.kt with JARVIS Device/Provider adapters | Integrated |
| Command grammar and streaming parser | actioncore/Commands.kt | Integrated |
| Risk scoring and safety gate | actioncore/Safety.kt | Integrated; high-risk confirmation fails closed |
| Instant commands | actioncore/Instant.kt | Integrated |
| Screen reader / element table | actioncore/ScreenReader.kt and Model.kt | Integrated using Android AccessibilityService |
| Model provider | Existing encrypted Gemini multi-key gateway | Adapted; text-only context |
| Android action executor | JarvisActionDevice.kt | Supported tap/long/swipe/scroll/type/open subset |
| Screenshot capture / image-based vision | Not yet implemented in JARVIS adapter | Pending |
| Confirmation overlay / task overlay | HUD status + fail-closed confirmation behavior | Partial |
| Stop control | HUD stop button and “stop automation” voice command | Integrated |

The JARVIS adapter intentionally does not copy Action Android's separate provider settings, API-key store, overlay framework or service lifecycle. Existing JARVIS API keys and app identity remain authoritative.
