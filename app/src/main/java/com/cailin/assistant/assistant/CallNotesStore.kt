package com.cailin.assistant.assistant

import com.cailin.assistant.data.EncryptedVault
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class CallNoteItem(
    val id: String = UUID.randomUUID().toString().take(8),
    val title: String,
    val content: String,
    val callerContext: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * AES-256 encrypted store for notes taken during calls or anytime via assistant.
 */
class CallNotesStore(private val vault: EncryptedVault) {

    private val gson = Gson()
    private val _notes = MutableStateFlow(load())
    val notes: StateFlow<List<CallNoteItem>> = _notes.asStateFlow()

    fun addNote(content: String, title: String = "", callerContext: String = ""): CallNoteItem? {
        val cleanContent = content.trim().take(1500)
        if (cleanContent.isEmpty()) return null
        val cleanTitle = title.trim().ifBlank {
            cleanContent.lineSequence().firstOrNull()?.take(48).orEmpty().ifBlank { "Call Note" }
        }
        val item = CallNoteItem(
            title = cleanTitle,
            content = cleanContent,
            callerContext = callerContext.trim().take(80)
        )
        val next = (listOf(item) + _notes.value).take(MAX_NOTES)
        persist(next)
        return item
    }

    fun removeNote(id: String): Boolean {
        val current = _notes.value
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return false
        persist(next)
        return true
    }

    fun search(query: String): List<CallNoteItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return _notes.value
        return _notes.value.filter {
            it.title.lowercase().contains(q) ||
                it.content.lowercase().contains(q) ||
                it.callerContext.lowercase().contains(q)
        }
    }

    fun deduplicateAndPreserve(): Int {
        val seen = HashSet<String>()
        val deduped = _notes.value.filter { note ->
            val key = "${note.title.lowercase()}|${note.content.lowercase()}"
            seen.add(key)
        }
        val removed = _notes.value.size - deduped.size
        if (removed > 0) persist(deduped)
        return removed
    }

    private fun load(): List<CallNoteItem> = runCatching {
        val raw = vault.getString(KEY_NOTES, "")
        if (raw.isBlank()) emptyList()
        else gson.fromJson<List<CallNoteItem>>(raw, object : TypeToken<List<CallNoteItem>>() {}.type).orEmpty()
    }.getOrDefault(emptyList())

    private fun persist(list: List<CallNoteItem>) {
        vault.putString(KEY_NOTES, gson.toJson(list))
        _notes.value = list
    }

    private companion object {
        const val KEY_NOTES = "cailin_call_notes_json"
        const val MAX_NOTES = 100
    }
}
