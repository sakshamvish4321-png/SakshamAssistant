# Cailin Voice Assistant (Android v2.0.0)

Native Kotlin + Jetpack Compose Android voice assistant (`com.cailin.assistant`) with Advanced Personalization and Security & Privacy:

- **Strict Minimal Design + Custom Themes:** Default pure `#000000` / `#FFFFFF` / `#808080` with `1 px` hairline dividers, plus optional `Midnight`, `Emerald`, `Amber Noir`, `Crimson`, and `Custom Accent` themes.
- **Dynamic 3D AI Orb:** 700-dot Fibonacci sphere supporting `Classic`, `Pulse`, `Vortex`, and `Minimal` styles with `Monochrome`, `Accent`, or `Reactive` coloring and adjustable motion speed.
- **Advanced Personalization:** Custom AI Personality presets + custom prompt, 8 Gemini voices + live preview, Custom Wake Words alongside `"hey cailin"`, Personalized Greetings, Language Preferences, Custom Commands, and toggleable Home Personalized Dashboard.
- **Security & Privacy:** AES-256-GCM `EncryptedVault` + `EncryptedSharedPreferences`, Biometric App Lock (Fingerprint/Face/Device PIN + configurable timeout), Secure API Key Storage (with optional biometric gate), Permission Management, Private Conversation Mode, Encrypted Memory Management, Data Export (JSON or passphrase-encrypted `.cailin`), Granular/Full Data Deletion, and Sensitive Action Confirmation gates.
- **Gemini Live & Voice Match:** Low-latency WebSocket (`models/gemini-3.1-flash-live-preview`), 16 kHz mic PCM with AEC/NS, 24 kHz low-latency playback, offline Vosk wake word (`vosk-model-small-en-us-0.15`), MFCC voice-match unlock, and full `CailinAccessibilityService` device control.

## How to Build the APK

### Option 1: GitHub Actions
1. Push to `main`.
2. Open the **Actions** tab → wait for **Build Cailin Debug APK** (~3–6 min) or download from **Releases**.
3. Download `Cailin-debug.apk`.

### Option 2: PC / Android Studio
```bash
gradle wrapper --gradle-version 8.9
./gradlew :app:assembleDebug
cp app/build/outputs/apk/debug/app-debug.apk ./Cailin-debug.apk
```

## Exact First-Run Setup Order
1. Install `Cailin-debug.apk`
2. Allow unknown sources if prompted
3. Open **Cailin**
4. Open **settings** → **api key** → paste your Gemini API key → tap **test** → tap **save**
5. Allow **microphone**, **notifications**, and **battery optimization exemption**
6. Turn on **phone control** (on Android 13+, tap **app info** → three dots → **Allow restricted settings**, then enable **Cailin** in Accessibility)
7. Say **"Hey Cailin"** (or tap the orb)
