# JARVIS — Android

An Android-first personal assistant inspired by the voice-and-screen agent architecture of [Freefall](https://github.com/walidboulanouar/freefall). This repository is an independent native Android implementation; it is not an official Freefall port.

> **Current status:** Foundation milestone (0.1.0). The project currently provides a native Compose shell, encrypted local API-key storage, a Gemini text-assistant connection, and an offline fallback. Cross-app automation, continuous wake-word listening, screen understanding, and advanced HUD behavior are not implemented yet.

## Target

- Android phones, with Samsung Galaxy M17 5G as the first target device.
- Kotlin + Jetpack Compose; no desktop runtime or Python backend required.
- Internet is only needed for Gemini requests. The shell and offline fallback work without it.
- No API keys are committed to this repository. Add your own key inside the app; it is encrypted using an Android Keystore AES-GCM key.

## Build

Open this repository in Android Studio and run the `app` configuration, or use a machine with JDK 17 and Gradle 8.9:

```bash
gradle :app:assembleDebug
```

The APK is created at `app/build/outputs/apk/debug/app-debug.apk`.

GitHub Actions builds a debug APK on pushes and pull requests. Download it from the workflow run's Artifacts section.

## First run

1. Install and open JARVIS.
2. Tap **Configure Gemini** and enter your own Google AI Studio API key.
3. Ask a question. Without a key or network, JARVIS uses a clearly labelled offline fallback.

**Keep API keys private.** Never paste a key into source code, an issue, a commit, or a public chat. Gemini usage is subject to Google's account, model, and quota limits.

## Android permissions and safety

Future screen automation will require the user to explicitly enable Android Accessibility and/or MediaProjection permissions. Android does not allow this app to silently grant those permissions or control other apps without the relevant system consent. Sensitive actions must remain confirmation-gated.

## Upstream inspiration and license

Freefall is MIT-licensed. Its architecture and safety-oriented interaction concepts are used as a reference; this repository is being rebuilt for Android in Kotlin rather than copying its macOS app or desktop-specific implementation. The upstream MIT notice is retained in [LICENSE](LICENSE).

## Roadmap

See [ROADMAP.md](ROADMAP.md) and [ARCHITECTURE.md](ARCHITECTURE.md).
