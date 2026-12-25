package com.cailin.assistant.data

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class MemoryEntry(
    val id: String,
    val fact: String,
    val category: String = "general",
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * Local AES-256 encrypted long-term memory store.
 * Automatically bypassed whenever Private Conversation Mode is enabled.
 */
class MemoryStore(private val vault: EncryptedVault) {

    private val gson = Gson()
    private val _memories = MutableStateFlow(readAll())
    val memories: StateFlow<List<MemoryEntry>> = _memories.asStateFlow()

    fun getAll(): List<MemoryEntry> = _memories.value

    fun addMemory(fact: String, category: String = "general"): MemoryEntry? {
        val clean = fact.trim()
        if (clean.isEmpty()) return null
        val cat = category.trim().lowercase().ifEmpty { "general" }

        val current = _memories.value.toMutableList()
        val duplicateIndex = current.indexOfFirst { it.fact.equals(clean, ignoreCase = true) }
        val entry = MemoryEntry(
            id = UUID.randomUUID().toString().take(8),
            fact = clean.take(240),
            category = cat,
            createdAtMs = System.currentTimeMillis()
        )
        if (duplicateIndex >= 0) {
            current[duplicateIndex] = entry
        } else {
            current.add(0, entry)
        }
        val capped = current.take(MAX_MEMORIES)
        persist(capped)
        return entry
    }

    fun removeMemory(id: String): Boolean {
        val current = _memories.value
        val updated = current.filterNot { it.id == id }
        if (updated.size == current.size) return false
        persist(updated)
        return true
    }

    fun forgetMatching(query: String): Int {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return 0
        val current = _memories.value
        val updated = current.filterNot {
            it.fact.lowercase().contains(needle) || it.id.equals(needle, ignoreCase = true)
        }
        val removed = current.size - updated.size
        if (removed > 0) persist(updated)
        return removed
    }

    fun clearAll() {
        persist(emptyList())
    }

    private fun readAll(): List<MemoryEntry> = runCatching {
        val raw = vault.getString(KEY_MEMORIES, "")
        if (raw.isBlank()) return emptyList()
        val type = object : TypeToken<List<MemoryEntry>>() {}.type
        gson.fromJson<List<MemoryEntry>>(raw, type).orEmpty()
    }.getOrDefault(emptyList())

    private fun persist(list: List<MemoryEntry>) {
        vault.putString(KEY_MEMORIES, gson.toJson(list))
        _memories.value = list
    }

    private companion object {
        const val KEY_MEMORIES = "ai_memories_json"
        const val MAX_MEMORIES = 60
    }
}
