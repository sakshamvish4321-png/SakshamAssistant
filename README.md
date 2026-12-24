# Cailin Voice Assistant (Android)

Native Kotlin + Jetpack Compose Android voice assistant (`com.cailin.assistant`) built from the complete 6-phase specification:

- **Strict Monochrome UI:** Pure `#000000` / `#FFFFFF` / `#808080` with `1 px` hairline dividers, dark/light inverse toggle, and a 700-dot 3D Fibonacci sphere orb.
- **Bring-Your-Own Gemini Key:** Stored strictly inside `EncryptedSharedPreferences` (`AES256_GCM` / `AES256_SIV`). Never logged or hardcoded.
- **Gemini Live Conversation:** Low-latency WebSocket (`models/gemini-3.1-flash-live-preview`), 16 kHz mic PCM with AEC/NS, 24 kHz low-latency playback, instant barge-in interruption, two-tone chime, 10s silence timeout, and quiet reconnects.
- **8 Voices + Live Switching:** `Aoede`, `Charon`, `Kore` (default), `Fenrir`, `Puck`, `Leda`, `Orus`, `Zephyr` with live preview and mid-conversation `set_voice`.
- **Offline Vosk Wake Word & Voice Match Unlock:** Bundled `vosk-model-small-en-us-0.15` (`app/src/main/assets/model-en-us/`) for `"hey cailin"`, `"ok cailin"`, `"cailin"` with strict single-mic-owner handoff, `PARTIAL_WAKE_LOCK`, and on-device MFCC voiceprint enrollment/verification (`EncryptedSharedPreferences`) for voice-matched unlocking.
- **Full Device Control & Safety:** Resilient `CailinAccessibilityService` + full device control tools (`get_device_status`, `open_settings`, `set_ringer_mode`, `set_brightness`, `unlock_device`, `list_apps`, `search_web`, `send_sms`, `swipe`, extended `press_key` system actions like `quick_settings`, `lock_screen`, `screenshot`, `power_dialog`, `split_screen`) alongside all core screen & direct tools, SHA-256 screen signature stale checks, post-action settling, `BlockedApps.kt`, Luhn card block, confirmation gates, 25-step limit, 3-repeat stuck detector, 5s timeout, and in-memory 50-entry audit ring.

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
