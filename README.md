# Cailin Voice Assistant (Android v6.7.0)

Native Kotlin + Jetpack Compose Android voice assistant (`com.cailin.assistant`) combining **Cailin v2.0.0 features** with **v6.6.0 Pixel Water Glass UI & Sakura graphics** and the **verified in-place OTA updater**:

- **v6.6.0 UI & Graphics:** Google Pixel + Water Glass (Liquid Glass) dark/light theme, translucent glass cards and pills, Sakura Pink + Cyan Glow palette, animated Sakura Petal Orbit overlay, reactive 3D 700-dot Fibonacci orb, and Cailin adaptive icon.
- **v2.0.0 Core Features Only:**
  - **Gemini Live:** Low-latency WebSocket (`models/gemini-3.1-flash-live-preview`), 16 kHz mic PCM with AEC/NS, 24 kHz low-latency playback.
  - **Offline Wake Word:** Vosk (`vosk-model-small-en-us-0.15`) listening for `"hey cailin"` and custom wake phrases.
  - **Voice Match Unlock:** MFCC speaker verification stored in `EncryptedSharedPreferences`.
  - **Phone Control (Accessibility):** `CailinAccessibilityService` screen inspection, gestures, and direct tools.
  - **Advanced Personalization:** Personality presets + custom prompt, 8 Gemini voices + live preview, themes & custom accent, dynamic orb style/color/speed, greetings, language, custom commands, and home dashboard toggle.
  - **Security & Privacy:** AES-256-GCM `EncryptedVault`, Biometric App Lock, biometric-gated API key storage, permission manager, private conversation mode, encrypted memories, JSON/encrypted `.cailin` export, granular/full data deletion, and sensitive action confirmation gates.
- **Verified In-Place OTA Updater:** Built-in Update Center checking GitHub Releases (or custom HTTPS manifest) with SHA-256 checksum and signing certificate (`expectedCertSha256`) verification for seamless in-place upgrades.

## Automated CI Build & Signing
Every push to `main` and every `v*` tag triggers `.github/workflows/build.yml`, which:
1. Scans source for leaked API keys
2. Runs JVM unit tests (`OtaUpdateSystemTest`, `SakuraPetalEngineTest`)
3. Signs `Cailin-debug.apk` with the permanent Cailin keystore
4. Verifies the APK signature with `apksigner verify --verbose --print-certs` and SHA-256 with `sha256sum -c`
5. Generates `update-manifest.json` and publishes the GitHub Release on `v*` tags
