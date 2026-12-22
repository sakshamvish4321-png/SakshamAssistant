package com.saksham.cailin.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String, // "user" or "assistant"
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val source: String = "local" // "local" | "cloud" | "action"
)

/**
 * Pure JSON serializer/deserializer so chat history can be unit-tested on the JVM.
 */
object ChatHistoryCodec {
    private val gson = Gson()
    private val listType = object : TypeToken<List<ChatMessage>>() {}.type

    fun encode(messages: List<ChatMessage>): String = gson.toJson(messages)

    fun decode(raw: String): List<ChatMessage> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            gson.fromJson<List<ChatMessage>>(raw, listType).orEmpty()
        }.getOrDefault(emptyList())
    }
}

/**
 * App-private local conversation history store with explicit clear/wipe support.
 */
class ChatHistoryStore(context: Context) {

    private val historyFile = File(context.applicationContext.filesDir, FILE_NAME)
    private val lock = Any()

    private val _messages = MutableStateFlow<List<ChatMessage>>(loadFromDisk())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    fun append(role: String, text: String, source: String = "local"): ChatMessage {
        val msg = ChatMessage(role = role, text = text.trim(), source = source)
        synchronized(lock) {
            val updated = (_messages.value + msg).takeLast(MAX_MESSAGES)
            _messages.value = updated
            saveToDisk(updated)
        }
        return msg
    }

    fun getRecentTurns(limit: Int = 10): List<ChatMessage> =
        _messages.value.takeLast(limit)

    fun clearHistory() {
        synchronized(lock) {
            _messages.value = emptyList()
            runCatching {
                if (historyFile.exists()) historyFile.delete()
            }
        }
    }

    private fun loadFromDisk(): List<ChatMessage> = runCatching {
        if (!historyFile.exists()) return emptyList()
        ChatHistoryCodec.decode(historyFile.readText())
    }.getOrDefault(emptyList())

    private fun saveToDisk(items: List<ChatMessage>) {
        runCatching {
            historyFile.writeText(ChatHistoryCodec.encode(items))
        }
    }

    private companion object {
        const val FILE_NAME = "cailin_chat_history.json"
        const val MAX_MESSAGES = 100
    }
}
