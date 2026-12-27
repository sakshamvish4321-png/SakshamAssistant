package com.cailin.assistant.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DiagnosticEvent(
    val timestampMs: Long,
    val tag: String,
    val message: String
) {
    fun formattedTime(): String = TIME_FMT.get()?.format(Date(timestampMs)) ?: ""

    private companion object {
        val TIME_FMT: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
            SimpleDateFormat("HH:mm:ss", Locale.US)
        }
    }
}

/**
 * Bounded in-memory diagnostic ring buffer (100 entries) for service, boot,
 * wake-word, and audio lifecycle inspection. Never logs secrets or user payloads.
 */
object DiagnosticLogger {
    private const val MAX_ENTRIES = 100
    private val lock = Any()
    private val buffer = ArrayDeque<DiagnosticEvent>(MAX_ENTRIES)
    private val _events = MutableStateFlow<List<DiagnosticEvent>>(emptyList())
    val events: StateFlow<List<DiagnosticEvent>> = _events.asStateFlow()

    fun log(tag: String, message: String) {
        val entry = DiagnosticEvent(
            timestampMs = System.currentTimeMillis(),
            tag = tag.trim().take(24),
            message = message.trim().take(220)
        )
        synchronized(lock) {
            if (buffer.size >= MAX_ENTRIES) buffer.removeFirst()
            buffer.addLast(entry)
            _events.value = buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _events.value = emptyList()
        }
    }
}
