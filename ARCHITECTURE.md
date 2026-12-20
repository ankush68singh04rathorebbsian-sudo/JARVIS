# JARVIS Android Architecture

## Product direction

JARVIS is a native-first Android assistant with a Capacitor WebView bridge. Its screen automation adapts the observe → plan → safety-check → act loop from Action Android while retaining JARVIS's own voice, Gemini gateway, encrypted key storage and Compose HUD.

## Implemented layers

- **Presentation:** Jetpack Compose HUD hosted above the registered Capacitor BridgeActivity WebView.
- **Capacitor:** bundled Android public web runtime, capacitor.config.json, registered JarvisBridge plugin and non-secret local state API.
- **Provider configuration:** editable Gemini API-key slots and ordered model list.
- **Secret storage:** AES-GCM encrypted settings; non-exportable AES key held by Android Keystore.
- **Provider gateway:** Gemini SSE streamGenerateContent, incremental text deltas, key rotation, model fallback and configurable cooldown.
- **Voice:** push-to-talk, optional foreground “Hey JARVIS” listener, app launching and Android TextToSpeech.
- **Action core:** adapted Action Android planner loop, command parser, instant command grammar, screen element model, screen reader and safety gate.
- **Android adapter:** user-enabled AccessibilityService reads visible accessibility labels and supports selected tap, long-press, swipe, scroll, type and app-open actions.
- **Safety:** dry-run planning; password values excluded; password typing blocked; high-risk confirmation requests fail closed until a dedicated confirmation UI exists; visible stop control and voice stop command.
- **Offline:** native shell, local settings and encrypted history remain on-device; Gemini-powered responses and agent planning require connectivity.
- **Build:** GitHub Actions runs unit tests and assembles a debug APK.

## Provider routing

1. Load encrypted settings.
2. Select preferred model, followed by enabled fallback models in user-defined order.
3. For each model, try enabled keys in insertion order.
4. On 401/403, temporarily suppress that key and try another.
5. On 429, cool down that key for that model and try another key.
6. On model-specific 400/404 or 503, advance to the next model.
7. Do not rotate credentials for ordinary malformed-prompt errors or generic network failures.
8. Stream response deltas to the HUD and queue speech in short chunks; retain the full response for conversation history.

Keys sharing a Google project can share quotas; key rotation is not an entitlement or quota bypass.

## Screen automation flow

1. The user enables JARVIS Screen Automation in Android Accessibility settings.
2. The user explicitly starts a task from the HUD or wake-word command.
3. ScreenReader extracts visible accessibility elements; password values are omitted.
4. Agent creates command lines incrementally; Commands validates them and SafetyGate evaluates risk.
5. Dry Run plans without acting. Act mode executes only supported Android actions.
6. If the safety gate requests confirmation, the current adapter refuses the action until a visible confirmation UI is available.
7. The user can stop the run from the HUD or say “Hey JARVIS, stop automation”.

**Current limitation:** this adapter does not yet capture screenshots or provide image-based vision. It relies on accessibility text and element IDs. Some apps expose little or no accessibility metadata. Visible app text may be sent to Gemini only when the user starts a screen task.

## Security invariants

- Never silently grant Android permissions or bypass OS restrictions.
- Never store provider secrets in Git, logs, analytics, WebView localStorage or plain SharedPreferences.
- Do not execute model-generated arbitrary shell/code.
- Treat screen contents and model responses as untrusted.
- Password field values are never read or typed by the Action adapter.
- Fail closed when a sensitive action needs confirmation; do not pretend confirmation occurred.
- Keep a visible stop/cancel path for automation.
- Android may block background app launches; use the notification affordance or bring JARVIS to the foreground.
