# Gemini Key and Model Failover

## User controls

Provider Settings supports:
- Up to 12 key slots, each with a label, masked suffix, and enabled toggle.
- A user-ordered list of Gemini model IDs.
- A preferred model that must exist in the list.
- Independent API-key and model failover switches.
- HTTP 429 cooldown from 10 seconds to 24 hours.

## Routing order

The preferred model is attempted first. Remaining models follow the configured list order. For each model, enabled keys are attempted in insertion order.

| Provider response | JARVIS behavior |
|---|---|
| 200–299 | Return the response and report model/key label |
| 401 / 403 | Mark key temporarily unavailable and try next enabled key |
| 429 | Cool down that key for this model and try next key |
| Model-specific 400 / 404 | Try next configured model |
| 500–599 | Try next configured model |
| Other 4xx | Stop; do not mask malformed requests as failover |
| Network IOException | Stop and report connectivity issue; do not burn through keys |

When all keys for one model have quota errors, the router can move to the next model. If the project-level quota is exhausted, other models may also fail.

## Cooldown details

429 cooldown is scoped to a key+model pair. This permits trying a different model with the same key if quotas are model-specific. Authentication failures are suppressed for one hour. Cooldown timers are in-memory and reset when the gateway process is recreated; persistent cooldown storage is a future improvement.

## Quota and account reality

API keys from one Google Cloud project can share project-level limits. Multiple keys do not multiply project quota and must not be used to evade provider limits. Use separate keys only for legitimate account/project separation and follow Google's terms and quotas.

## Security

Secrets are encrypted with AES-GCM using an Android Keystore-managed key. The full key is never rendered in the settings list. Never include keys in bug reports or commits.
