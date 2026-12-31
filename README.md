# Cailin Voice Assistant (Android v6.6.0)

Native Kotlin + Jetpack Compose Android AI assistant (`com.cailin.assistant`) featuring **Instant-Response `"Hey Cailin"` Wake Word & Auto-Restart (v6.6.0)** (strict `"Hey Cailin"`-only trigger with full Vosk `Gr.fst` phonetic coverage, immediate Gemini Live & offline spoken wake acknowledgement, zero-race mic handoff & HAL cooldown auto-restart, self-healing Vosk loader, and instant lockscreen wake-up), **Floating Gemini Wake Overlay**, **Speaker-Only Voice Match (Multi-Template)**, **Ultra-Fast Live Screen Reading (`read_screen` + ML Kit OCR fallback)**, **Dynamic Gemini Model Selection (v6.3.0)**, **Live Voice Captions & Transcript Sync**, **Encrypted/JSON Backup Restore**, **In-App Crash Reporter**, **Equal AI 10s Auto-Answer & Call Screening Assistant**, **Dark Liquid Glass + Sakura Pink + Cyan Glow** visual system, **SHA-256 & Signing-Cert Verified GitHub OTA Updates**, Smart Call Management & `InCallService`, Persistent Accessibility Service, 12-point Reliability Dashboard, Sakura Petal Orbit Holographic Orb, Multi-LLM Cloud Routing, Autonomous Agent, Multimodal Analysis, and AES-256 Security & Privacy:

- **Equal AI Auto-Answer & AI Call Screening Assistant (v6.1.0):**
  - Android `CallScreeningService` (`CailinCallScreeningService`) screens unknown numbers while keeping known contacts, offline calls, and takeover calls from your Indian AI DID ringing normally.
  - Sends pre-call matching signal (`POST /api/v1/call-signal`) before forwarding via "When busy" (`rejectCall`) or "When unanswered" (`setSilenceCall`), since Exotel `ForwardedFrom` is deprecated and DoT disabled USSD forwarding.
  - Live neon waveform animation, real-time Hinglish/English transcript, v2 Quick Replies (`"Parcel darwaze pe rakh do"`), Call Takeover, Category Tags (`delivery`, `spam`, `bank`, `personal`, `promo`), Promo auto-mute, Custom instructions, Phase 0 built-in test mode, Operator-wise India forwarding guide (Jio/Airtel/Vi/BSNL), and DPDP recording auto-delete.
  - Complete Python + Pipecat + Exotel AgentStream backend included in [`backend/`](backend/).
- **Mobile Wake-Up, Lock Screen Open & Upgraded Device Control:**
  - Dedicated `wake_screen` (`"phone wake up karo"` / `"screen on karo"`) and upgraded `unlock_device` (`"lock screen kholo"`) supporting Voice Match, swipe-lock auto-dismissal via Accessibility, and instant system PIN/biometric prompt opening.
  - Direct `take_screenshot` (`"screenshot lo"`), `open_camera` (`"selfie camera kholo"`), and expanded Hinglish phonetic wake aliases + resilient post-call mic recovery.

- **Smart Call Management & Optional Default Dialer (`InCallService`):** Incoming/outgoing call detection, contact lookup, live duration tracking, answer/reject/end/hold/resume, speaker & mute controls, and premium Cailin `CallScreenActivity` (never replaces your default dialer silently; requests role only with explicit user approval).
- **Multilingual Hey Cailin Call Control:** Understands Hindi, English, and Hinglish call commands with explicit confirmation for sensitive or ambiguous actions.
- **Silent During-Call Assistant & Task Engine:** Encrypted during-call notes, quick reminders, contact search, calendar lookup, safe calculator, message draft preparation (never auto-sends), optional floating assistant pill (`SYSTEM_ALERT_WINDOW`), and queued task engine with progress, approval gates, cancellation, and retry—while pausing AI speech during active calls.
- **Accessibility Persistence & Separate Controls:** Dedicated `AccessibilityStateManager` monitoring `onServiceConnected`, `onUnbind`, and Android Settings changes with clear warnings, plus separate **Stop AI Processing**, **Pause Voice Listening**, **Pause Automation**, **Resume Assistant**, and **Accessibility Status** controls (stopping Cailin never disables Android Accessibility).
- **Permissions & Reliability Dashboard:** Live 10-point diagnostic view covering Phone, Default Dialer, Call Service, Accessibility, Microphone, Notifications, Background Service, Wake Word, Automation, and Active Call status.
- **Smart OTA In-Place Auto-Update & Data Migration:** Checks GitHub Releases or a configurable HTTPS manifest, supports resumable HTTPS downloads with Wi-Fi-only & storage checks, verifies SHA-256 + signing certificate match before installing via Android `PackageInstaller` in-place (preserving all user data, chat history, wake words, and encrypted memories), and runs non-destructive schema migrations.
  - **Permanent CI Signing Note:** Set repository secrets `CAILIN_KEYSTORE_BASE64`, `CAILIN_KEYSTORE_PASSWORD`, `CAILIN_KEY_ALIAS`, and `CAILIN_KEY_PASSWORD` in GitHub Actions so every CI release APK shares the exact same signing key for seamless in-place updates without uninstalling.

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
