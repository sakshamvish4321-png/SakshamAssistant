# Cailin Voice Assistant (Android)

Native Kotlin + Jetpack Compose + native `llama.cpp` (`arm64-v8a`) Android voice assistant with offline-first local AI, real-time voice conversation, and optional Gemini Live cloud support.

## Core Architecture

- **Offline Local LLM (`llama.cpp` + JNI):** Runs `Qwen2.5-0.5B-Instruct-Q4_K_M.gguf` locally on-device (`arm64-v8a`, KleidiAI + GGML CPU variants), with streaming tokens, KV-cache context shifting, configurable context window (`1024`/`2048`/`4096`) and threads (`2`/`4`/`6`), and `onTrimMemory` low-RAM handling.
- **Consent-Only Model Storage:** Model files live in app-private storage (`filesDir/models/`) and are **never** downloaded automatically. Users tap **Download (~469 MB)** or **Import .gguf** in **Settings → Local Model**.
- **Real-Time Offline Voice Pipeline:**
  - `Mic → Offline SpeechRecognizer / Vosk Dictation Fallback (with VAD) → Local LLM → Sentence-Streaming Offline TTS → Speaker`
  - Supports continuous hands-free conversation mode, natural barge-in interruption while Cailin speaks, and English / Hindi / Hinglish.
- **Intelligent Engine Manager:** Local AI is the default offline-first engine. Automatically falls back to Local AI when internet is unavailable or cloud fails without exposing raw API errors.
- **Preserved Cailin Features:**
  - Strict monochrome `#000000` / `#FFFFFF` / `#808080` UI with `1 px` hairline dividers, dark/light toggle, and 700-dot 3D Fibonacci sphere orb (`idle`, `listening`, `thinking`, `speaking`, `offline`).
  - Offline Vosk wake word (`"hey cailin"`, `"ok cailin"`, `"cailin"`) with `SakshamForegroundService` and strict single-mic-owner handoff.
  - `SakshamAccessibilityService` + 16 phone-control tools + `BlockedApps` + Luhn + confirmation safety guards.
  - Optional Gemini API key stored strictly inside `EncryptedSharedPreferences` (`AES256_GCM` / `AES256_SIV`).

## Model Installation Instructions

1. Open **Cailin** → **settings** → **local model**.
2. Tap **download (~469 mb)** (requires internet once) **or** tap **import .gguf** to select a pre-downloaded `qwen2.5-0.5b-instruct-q4_k_m.gguf` file on your device.
3. Wait for GGUF header verification, then tap **load model** (or start voice/text chat to auto-load).
4. *(Recommended for Hindi & offline Android STT/TTS)* Open **settings** → **offline voice** → **system tts packs** to check/install offline English (`en-IN`/`en-US`) and Hindi (`hi-IN`) voice data on your device. If Android's offline speech pack is missing, Cailin automatically falls back to the bundled offline Vosk English recognizer.

## Build Instructions

### Option 1: GitHub Actions (Recommended)
1. Push to `main`.
2. GitHub Actions automatically fetches `ggml-org/llama.cpp` (`b13602`), runs `:app:testDebugUnitTest`, compiles `arm64-v8a` native CMake/NDK binaries, and builds `Cailin-debug.apk`.
3. Download the **`Cailin-debug-apk`** artifact from the **Actions** tab.

### Option 2: Local / PC Build (JDK 17, Android SDK 35, NDK 27.2, CMake 3.22.1)
```bash
bash scripts/fetch_llama_cpp.sh
gradle wrapper --gradle-version 8.9
./gradlew :app:testDebugUnitTest :app:assembleDebug
cp app/build/outputs/apk/debug/app-debug.apk ./Cailin-debug.apk
```
