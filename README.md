# Cailin Voice Assistant (Android v4.0.0)

Native Kotlin + Jetpack Compose Android AI assistant (`com.cailin.assistant`) featuring Always-Ready Voice Activation, Sakura Petal Orbit Holographic Orb, Assistant Control Center, Offline `llama.cpp` Engine, Multi-LLM Intelligence, Multimodal Analysis, Autonomous Agent, Developer Studio, Internet Intelligence, Personalization, and Security & Privacy:

- **Sakura Circular Petal Orbit & Pooled Particle Engine:** Custom `SakuraPetalEngine` + `SakuraPetalOverlay` around the central 700-dot Fibonacci Orb (`IDLE` continuous orbit, `WAKE` circular energy pulse, `LISTENING` mic-reactive ring, `THINKING` spiral trails, `SPEAKING` multi-directional gravity + air-drag scatter synced to TTS/audio amplitude, and seamless post-speech orbit restoration, with High/Balanced/Low performance & Reduced Motion modes).
- **Auto-Start After Reboot & Reliable Foreground Service:** `CailinBootReceiver` (`BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`), Start-on-Boot toggle, Android 13+ permission checks, graceful Android 14+ FGS fallback notification, duplicate service guard, and `DiagnosticLogger`.
- **Multiple & Custom Wake Word Management:** Encrypted `WakeWordStore` (`"hey cailin"`, `"hi cailin"`, `"hello cailin"` + custom phrases), add/edit/delete/toggle/default cards, sensitivity slider, language selection, `always-on`/`low-power`/`tap-only` listening modes, and real live mic Vosk tester.
- **Assistant Control Center & Voice Tuning:** Dedicated Control Center with live assistant/wake/mic/service/network/model telemetry, battery optimization guidance, adjustable voice speed & pitch, Sakura & reduced-motion controls, and live diagnostic logs.
- **All v1.x–v3.0.0 Capabilities Preserved:** Multi-LLM Router, Offline `llama.cpp` + Vosk/TTS, Autonomous Agent & WorkManager Scheduler, Semantic Vector Memory, Multimodal CameraX/PDF/OCR/Audio/Video, Android System Integration, Developer Studio, Internet Intelligence, Personalization, and AES-256 Security & Privacy.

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
