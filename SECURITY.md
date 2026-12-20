# Security Policy

## Reporting

Do not publish API keys, personal data, screenshots containing private information, or exploit details in public issues. For sensitive reports, contact the repository owner privately through GitHub.

## Secret handling

- Add Gemini keys only through the app's Provider Settings.
- Keys are encrypted at rest with AES-GCM and an Android Keystore key.
- Never commit secrets or paste them into issue descriptions.
- Do not log authorization headers, request bodies containing secrets, or raw provider responses that may echo secrets.
- If a key is exposed, revoke it in Google AI Studio/Cloud Console and replace it.

## Android permissions

JARVIS must use Android's permission and consent flows. It must not hide microphone/screen capture state, silently grant Accessibility, bypass permission dialogs, or run covert monitoring.

## Agent safety

Model output is untrusted. Future automation must validate every action against an allowlist, require confirmation for sensitive/irreversible actions, and provide a visible stop mechanism.
