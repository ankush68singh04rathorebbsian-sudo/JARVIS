# JARVIS update and data-retention contract

## Stable identity

- Android application ID: `com.jarvis.android`
- Capacitor app ID: `com.jarvis.android`
- Do not change either ID for an ordinary update.
- Do not uninstall the current app before installing an update.
- Keep the same signing certificate for every APK distributed as an update.

## Signing in GitHub Actions

Configure these repository Actions secrets once:

| Secret | Value |
|---|---|
| `JARVIS_KEYSTORE_BASE64` | Base64 of the persistent JKS/PKCS12 keystore |
| `JARVIS_KEYSTORE_PASSWORD` | Keystore password |
| `JARVIS_KEY_ALIAS` | Key alias |
| `JARVIS_KEY_PASSWORD` | Key password |

Generate a keystore locally with a unique alias and strong passwords, then base64-encode it before adding it as a GitHub Actions secret. Never commit the keystore or passwords to the repository. Keep a secure offline backup of the keystore; losing it means future APKs cannot be signed as updates to installations using that certificate.

CI retains a development fallback so pull requests can still build when secrets are unavailable. That fallback uses the ephemeral GitHub runner debug key and is not suitable for dependable update delivery.

## What survives an in-place update

- App-private SharedPreferences and databases.
- JARVIS's encrypted Gemini provider settings, provided the Android Keystore alias and ciphertext format remain compatible.
- Encrypted conversation history.
- Capacitor WebView data stored under the same application identity.

## What does not survive automatically

- Uninstalling the app or clearing its storage.
- Changing the application ID.
- Installing an APK signed by a different certificate.
- Restoring Android Keystore-encrypted preferences on another device; Android Keystore keys are device-bound.

## Secret boundary

Gemini keys remain exclusively in `ProviderConfigStore` (AES-GCM with Android Keystore). Do not move provider keys into Capacitor WebView storage, JavaScript, logs, exported backups, or plain SharedPreferences. Capacitor storage is for non-secret UI preferences and app state only.

## Capacitor integration boundary

Capacitor is already declared in the Gradle and npm project. The current shipped HUD remains native Compose; `www/` is the local web asset directory for hybrid screens and JS features. Native voice, wake-word and accessibility services must remain Android services and must not be replaced by WebView-only implementations.
