# Cailin Voice Assistant (Android v4.1.0)

Native Kotlin + Jetpack Compose Android AI assistant (`com.cailin.assistant`) featuring Instant Gemini-Style Wake Word Activation, Ultra-Low-Latency Gemini Live Conversation, Lock Screen Wake & Voice Match Unlock, Android 17-Ready Accessibility Service, Sakura Petal Orbit Holographic Orb, Assistant Control Center, Multi-LLM Cloud Routing, Multimodal Analysis, Autonomous Agent, Developer Studio, Internet Intelligence, Personalization, and Security & Privacy:

- **Instant Google-Gemini-Style Wake Word & Voice Match:** Real-time Vosk `partialResult` streaming (~32ms chunks) with phonetic neighbor coverage, `NoiseSuppressor`, rolling RMS energy gate, and normalized MFCC speaker verification (`VoiceMatcher`) with adjustable threshold (`55%–88%`).
- **Ultra-Low-Latency Gemini Live:** Parallel WebSocket handshake + pre-setup PCM audio buffering (`LiveVoiceSession`), 320ms VAD endpointing (`LiveProtocol`), 60ms mic startup mute, and low-latency 24 kHz `AudioTrack`.
- **Lock Screen & Android 17 Accessibility:** `ACTION_LOCKSCREEN_ASSIST` screen wake & full-screen intent support when woken while locked, plus `typeWindowsChanged` & `node.refresh()` compatibility for Android 14–17 `CailinAccessibilityService`.
- **Sakura Circular Petal Orbit & Pooled Particle Engine:** Custom `SakuraPetalEngine` + `SakuraPetalOverlay` around the central 700-dot Fibonacci Orb (`IDLE` continuous orbit, `WAKE` circular energy pulse, `LISTENING` mic-reactive ring, `THINKING` spiral trails, `SPEAKING` multi-directional gravity + air-drag scatter synced to audio amplitude, and seamless post-speech orbit restoration).
- **Auto-Start After Reboot & Control Center:** `CailinBootReceiver`, duplicate service guard, `DiagnosticLogger`, Wake Word Management UI, and Assistant Control Center.
- **Cloud Multi-LLM & Full Feature Suite:** `Gemini`, `OpenAI`, `Claude`, `Custom OpenAI-compatible` endpoints (local `llama.cpp` LLM removed), Autonomous Agent & WorkManager Scheduler, Semantic Vector Memory, Multimodal CameraX/PDF/OCR/Audio/Video, Android System Integration, Developer Studio, Internet Intelligence, Personalization, and AES-256 Security & Privacy.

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
