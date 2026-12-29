package com.cailin.assistant.data

object CailinConstants {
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
    const val MIC_MUTE_STARTUP_MS = 60L
    const val INACTIVITY_TIMEOUT_MS = 14_000L
    const val KEY_TEST_TIMEOUT_MS = 9_000L
    const val ERROR_BANNER_MS = 4_500L
    const val MAX_RECONNECT_RETRIES = 2

    const val NOTIFICATION_CHANNEL_ID = "cailin_service_channel"
    const val NOTIFICATION_ID = 1001
    const val ACTION_STOP = "com.cailin.assistant.ACTION_STOP"
    const val ACTION_STOP_AI = "com.cailin.assistant.ACTION_STOP_AI"
    const val ACTION_PAUSE_VOICE = "com.cailin.assistant.ACTION_PAUSE_VOICE"
    const val ACTION_RESUME_ASSISTANT = "com.cailin.assistant.ACTION_RESUME_ASSISTANT"
    const val ACTION_START_SESSION = "com.cailin.assistant.ACTION_START_SESSION"
    const val ACTION_LOCKSCREEN_ASSIST = "com.cailin.assistant.ACTION_LOCKSCREEN_ASSIST"

    const val MAX_AGENT_STEPS = 25
    const val TOOL_TIMEOUT_MS = 5_000L
    const val MAX_TOOL_HISTORY = 50
    const val MAX_SCREEN_ELEMENTS = 60
}
