package com.saksham.cailin.data

object SakshamConstants {
    const val MODEL_ID = "models/gemini-3.1-flash-live-preview"
    const val WS_BASE_URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    const val DEFAULT_VOICE = "Kore"
    val ALL_VOICES = listOf(
        "Aoede",
        "Charon",
        "Kore",
        "Fenrir",
        "Puck",
        "Leda",
        "Orus",
        "Zephyr"
    )
    val FEMALE_VOICES = setOf("Kore", "Aoede", "Leda", "Zephyr")

    // Single source of truth for offline wake word phrases.
    val WAKE_PHRASES = listOf("hey cailin", "ok cailin", "cailin")

    const val MIC_SAMPLE_RATE = 16_000
    const val PLAYBACK_SAMPLE_RATE = 24_000
    const val MIC_CHUNK_BYTES = 640 // 20 ms of 16 kHz mono 16-bit PCM
    const val MIC_MUTE_STARTUP_MS = 180L
    const val INACTIVITY_TIMEOUT_MS = 10_000L
    const val KEY_TEST_TIMEOUT_MS = 9_000L
    const val ERROR_BANNER_MS = 4_500L
    const val MAX_RECONNECT_RETRIES = 2

    const val NOTIFICATION_CHANNEL_ID = "cailin_service_channel"
    const val NOTIFICATION_ID = 1001
    const val ACTION_STOP = "com.saksham.cailin.ACTION_STOP"
    const val ACTION_START_SESSION = "com.saksham.cailin.ACTION_START_SESSION"

    const val MAX_AGENT_STEPS = 25
    const val TOOL_TIMEOUT_MS = 5_000L
    const val MAX_TOOL_HISTORY = 50
    const val MAX_SCREEN_ELEMENTS = 60

    // Offline Local LLM (Qwen2.5-0.5B-Instruct GGUF Q4_K_M via llama.cpp)
    const val LOCAL_MODEL_NAME = "Qwen2.5-0.5B-Instruct (Q4_K_M)"
    const val LOCAL_MODEL_FILENAME = "qwen2.5-0.5b-instruct-q4_k_m.gguf"
    const val LOCAL_MODEL_URL =
        "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf"
    const val LOCAL_MODEL_EXPECTED_BYTES = 491_400_032L
    const val LOCAL_MODEL_MIN_BYTES = 50_000_000L

    const val DEFAULT_LOCAL_CONTEXT_SIZE = 2048
    const val DEFAULT_LOCAL_THREADS = 4
    val SUPPORTED_CONTEXT_SIZES = listOf(1024, 2048, 4096)
    val SUPPORTED_THREAD_COUNTS = listOf(2, 4, 6)
    val SUPPORTED_STT_LANGUAGES = listOf("auto", "en-IN", "en-US", "hi-IN")
}
