# Cailin Voice Assistant (Android v3.0.0)

Native Kotlin + Jetpack Compose Android AI assistant (`com.cailin.assistant`) combining Real-Time Voice, Offline `llama.cpp` Engine, Multi-LLM Intelligence, Multimodal Analysis, Autonomous Agent, Developer Studio, Internet Intelligence, Personalization, and Security & Privacy:

- **1. Advanced AI Intelligence:** Multi-LLM Router (`Gemini`, `OpenAI`, `Claude`, `Custom OpenAI-compatible`, `Local llama.cpp`), Smart Model Selection, Automatic Failover, Advanced Reasoning Mode, Long-Term Context & Rolling Summarization, Context-Aware Suggestions, and Preference Learning.
- **2. Advanced Voice Intelligence:** Real-time Gemini Live 3.1 Flash voice (`Kore` + 7 voices), Offline Vosk STT + Android STT, Offline Female TTS, Emotion-Aware Speech, Acoustic VAD + Barge-in, Optional Speaker Verification, and Custom Wake Word (`"hey cailin"` + custom phrases).
- **3. Autonomous AI Agent:** AI Task Planner, Multi-Step Execution with Live Progress, Smart Workflows, WorkManager Scheduled AI Tasks, Browser/Accessibility Automation, and User Approval before Sensitive Actions.
- **4. Advanced Memory System:** Encrypted Short-Term & Long-Term Memory, Conversation Summarization, On-Device Semantic Vector Search, Editable User Profile, Local Knowledge Base, and JSON Import/Export.
- **5. Multimodal Intelligence:** Image Recognition, Live CameraX Analysis, On-Device ML Kit OCR, Native `PdfRenderer` PDF Intelligence, Audio Understanding, Video Keyframe Summarization, and Multi-File Upload.
- **6. Android System Integration:** App Launching, Accessibility Control, Permission-Based Notification Understanding, Battery/Device Status, Clipboard Assistance, WorkManager Reminders, Alarms/Timers, MediaStore File Search, and Share-to-Cailin Integration.
- **7. Developer Intelligence:** AI Coding Assistant, Code Gen/Debug/Docs, Terminal Assistant, GitHub Repo & Tree Analysis, REST API Tester, and Error Log Analyzer.
- **8. Internet Intelligence:** Real-Time Web Search with Citations, Website Content Analysis, Fact Verification, News RSS Intelligence, Open-Meteo Weather, and Smart Translation.
- **9. Offline AI Engine:** Native `arm64-v8a` `llama.cpp` GGUF inference (`Qwen2.5-0.5B`, `SmolLM2-360M`, `Llama-3.2-1B`, or local `.gguf` import), Local Vector RAG, Offline Voice/TTS, and Automatic Online/Offline Switching.
- **10 & 11. Personalization & Security:** Custom AI Personality, Themes & Dynamic Orb, Personalized Dashboard, AES-256-GCM EncryptedVault, Biometric App Lock, Private Conversation Mode, Data Export/Deletion, and Sensitive Action Gates.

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
