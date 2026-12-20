# JARVIS Android Architecture

## Product direction

JARVIS adapts the Freefall agent loop to Android: observe the user's explicitly shared context, plan a task, validate the plan against a policy gate, execute only permitted Android actions, and report the result. Freefall's macOS/desktop runtime is not a drop-in Android dependency.

## Current implementation

- **Presentation:** Jetpack Compose HUD shell.
- **Provider configuration:** editable Gemini API-key slots and ordered model list.
- **Secret storage:** AES-GCM encrypted settings; non-exportable AES key held by Android Keystore.
- **Provider gateway:** transport abstraction, typed HTTP failures, API-key rotation, model fallback, configurable cooldown.
- **Offline:** app shell and settings remain local; remote Gemini generation requires connectivity.
- **Build:** GitHub Actions runs unit tests and assembles a debug APK.

## Provider routing

1. Load encrypted settings.
2. Select preferred model, followed by enabled fallback models in user-defined order.
3. For each model, try enabled keys in insertion order.
4. On 401/403, temporarily suppress that key and try another.
5. On 429, cool down that key for that model and try another key.
6. On model-specific 400/404 or 503, advance to the next model.
7. Do not rotate credentials for ordinary malformed-prompt errors or generic network failures.
8. Return the successful model/key label and attempt count; never expose the secret.

Cooldown is currently in-memory for the lifetime of the gateway instance. A process restart resets timers. Keys sharing a Google project can share quotas; key rotation is not an entitlement or quota bypass.

## Planned agent layers

- **Observation:** explicit prompt first; later opt-in push-to-talk, SpeechRecognizer, and MediaProjection.
- **Planner:** provider-independent request/result contract; model output is untrusted input.
- **Policy gate:** allowlisted actions, parameter validation, cancellation, and confirmation for irreversible/sensitive actions.
- **Android adapters:** intents for supported app/system actions; user-enabled AccessibilityService for visible UI interaction.
- **HUD:** lifecycle-aware foreground/overlay surfaces only after the relevant system permissions.
- **Recovery:** bounded retries, timeouts, task state, event log without secrets, and graceful offline behavior.

## Security invariants

- Never silently grant Android permissions or bypass OS restrictions.
- Never store provider secrets in Git, logs, analytics, or crash reports.
- Do not execute model-generated arbitrary shell/code.
- Treat screen contents and model responses as untrusted.
- Require confirmation before sending, deleting, purchasing, paying, changing security settings, or entering credentials.
- Provide a visible stop/cancel path for any future automation.
- Do not claim a feature is available until its Android implementation and tests exist.
