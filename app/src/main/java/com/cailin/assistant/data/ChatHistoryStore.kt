package com.cailin.assistant.data

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import kotlin.math.sqrt

data class ChatMessage(
    val id: String = UUID.randomUUID().toString().take(8),
    val role: String,
    val text: String,
    val source: String = "ai",
    val timestampMs: Long = System.currentTimeMillis()
)

data class UserProfile(
    val bio: String = "",
    val city: String = "",
    val interests: String = "",
    val learnedPreferences: List<String> = emptyList()
)

data class KnowledgeDoc(
    val id: String = UUID.randomUUID().toString().take(8),
    val title: String,
    val content: String,
    val tags: String = "general",
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * Combines Short-Term Conversation Window, Conversation Summarization,
 * Editable User Profile, Preference Learning, and Local Vector Semantic Search
 * over Memories + Local Knowledge Base (all stored encrypted in EncryptedVault).
 */
class ChatHistoryStore(
    private val vault: EncryptedVault,
    private val securityStore: SecurityStore,
    private val memoryStore: MemoryStore
) {
    private val gson = Gson()

    private val _messages = MutableStateFlow(loadMessages())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _conversationSummary = MutableStateFlow(vault.getString(KEY_SUMMARY, ""))
    val conversationSummary: StateFlow<String> = _conversationSummary.asStateFlow()

    private val _profile = MutableStateFlow(loadProfile())
    val profile: StateFlow<UserProfile> = _profile.asStateFlow()

    private val _knowledgeDocs = MutableStateFlow(loadKnowledgeDocs())
    val knowledgeDocs: StateFlow<List<KnowledgeDoc>> = _knowledgeDocs.asStateFlow()

    fun append(role: String, text: String, source: String = "ai") {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val msg = ChatMessage(role = role, text = clean, source = source)
        val updated = (_messages.value + msg).takeLast(MAX_SHORT_TERM_MESSAGES)
        _messages.value = updated

        if (!securityStore.current().privateMode) {
            vault.putString(KEY_MESSAGES, gson.toJson(updated))
            if (role == "user" && securityStore.current().autoMemoryEnabled) {
                learnPreferencesFromText(clean)
            }
            if (updated.size >= 16) {
                rebuildRollingSummary(updated)
            }
        }
    }

    fun clearConversation() {
        _messages.value = emptyList()
        _conversationSummary.value = ""
        vault.remove(KEY_MESSAGES)
        vault.remove(KEY_SUMMARY)
    }

    fun updateProfile(bio: String, city: String, interests: String) {
        val next = _profile.value.copy(
            bio = bio.trim().take(240),
            city = city.trim().take(80),
            interests = interests.trim().take(200)
        )
        _profile.value = next
        vault.putString(KEY_PROFILE, gson.toJson(next))
    }

    fun addKnowledgeDoc(title: String, content: String, tags: String = "general"): KnowledgeDoc? {
        val t = title.trim().take(80)
        val c = content.trim().take(4000)
        if (t.isEmpty() || c.isEmpty()) return null
        val doc = KnowledgeDoc(title = t, content = c, tags = tags.trim().ifEmpty { "general" })
        val next = (listOf(doc) + _knowledgeDocs.value).take(50)
        _knowledgeDocs.value = next
        vault.putString(KEY_KB_DOCS, gson.toJson(next))
        return doc
    }

    fun removeKnowledgeDoc(id: String) {
        val next = _knowledgeDocs.value.filterNot { it.id == id }
        _knowledgeDocs.value = next
        vault.putString(KEY_KB_DOCS, gson.toJson(next))
    }

    /**
     * Local on-device semantic vector search (TF + character 3-gram cosine similarity)
     * across both encrypted Long-Term Memories and Local Knowledge Base documents.
     */
    fun semanticSearch(query: String, limit: Int = 5): List<Pair<String, Float>> {
        val qVec = vectorize(query)
        if (qVec.isEmpty()) return emptyList()

        val candidates = mutableListOf<Pair<String, Float>>()
        if (!securityStore.current().privateMode) {
            memoryStore.getAll().forEach { mem ->
                val score = cosine(qVec, vectorize("${mem.category} ${mem.fact}"))
                if (score > 0.08f) candidates.add("[memory:${mem.category}] ${mem.fact}" to score)
            }
        }
        _knowledgeDocs.value.forEach { doc ->
            val score = cosine(qVec, vectorize("${doc.title} ${doc.tags} ${doc.content}"))
            if (score > 0.08f) {
                val snippet = doc.content.take(220)
                candidates.add("[kb:${doc.title}] $snippet" to score)
            }
        }
        return candidates.sortedByDescending { it.second }.take(limit)
    }

    fun buildContextSuggestions(lastReply: String): List<String> {
        val suggestions = mutableListOf<String>()
        val lower = lastReply.lowercase()
        when {
            lower.contains("error") || lower.contains("exception") || lower.contains("bug") -> {
                suggestions.add("Explain root cause")
                suggestions.add("Write a unit test for this fix")
            }
            lower.contains("weather") || lower.contains("forecast") -> {
                suggestions.add("Any rain today?")
                suggestions.add("Set a morning reminder")
            }
            lower.contains("code") || lower.contains("function") || lower.contains("kotlin") -> {
                suggestions.add("Add doc comments")
                suggestions.add("Optimize for performance")
            }
            else -> {
                suggestions.add("Summarize key points")
                suggestions.add("Turn this into action steps")
            }
        }
        if (_knowledgeDocs.value.isNotEmpty()) {
            suggestions.add("Search my knowledge base")
        }
        return suggestions.distinct().take(3)
    }

    private fun learnPreferencesFromText(text: String) {
        val lower = text.lowercase()
        val learned = _profile.value.learnedPreferences.toMutableList()
        val candidates = listOf(
            "prefer short" to "Prefers concise replies",
            "reply in hindi" to "Prefers Hindi replies",
            "hinglish" to "Prefers Hinglish style",
            "i live in " to text.take(100),
            "my favorite " to text.take(100),
            "remember i like " to text.take(100)
        )
        var changed = false
        for ((cue, note) in candidates) {
            if (lower.contains(cue) && learned.none { it.equals(note, ignoreCase = true) }) {
                learned.add(0, note)
                memoryStore.addMemory(note, "preference")
                changed = true
            }
        }
        if (changed) {
            val next = _profile.value.copy(learnedPreferences = learned.take(15))
            _profile.value = next
            vault.putString(KEY_PROFILE, gson.toJson(next))
        }
    }

    private fun rebuildRollingSummary(msgs: List<ChatMessage>) {
        val older = msgs.dropLast(6)
        if (older.isEmpty()) return
        val bullets = older.takeLast(8).joinToString(" | ") {
            "${it.role}: ${it.text.take(75)}"
        }
        _conversationSummary.value = bullets
        vault.putString(KEY_SUMMARY, bullets)
    }

    private fun vectorize(text: String): Map<String, Float> {
        val clean = text.lowercase().replace(TOKEN_CLEAN_REGEX, " ").trim()
        if (clean.isEmpty()) return emptyMap()
        val map = HashMap<String, Float>()
        val words = clean.split(TOKEN_WS_REGEX).filter { it.length >= 2 }
        for (w in words) {
            map[w] = (map[w] ?: 0f) + 1.5f
            if (w.length >= 3) {
                for (i in 0..w.length - 3) {
                    val tri = w.substring(i, i + 3)
                    map[tri] = (map[tri] ?: 0f) + 0.5f
                }
            }
        }
        return map
    }

    private fun cosine(a: Map<String, Float>, b: Map<String, Float>): Float {
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for ((k, v) in a) {
            normA += v * v
            b[k]?.let { dot += v * it }
        }
        for (v in b.values) normB += v * v
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom > 0f) dot / denom else 0f
    }

    private fun loadMessages(): List<ChatMessage> = runCatching {
        val raw = vault.getString(KEY_MESSAGES, "")
        if (raw.isBlank()) emptyList()
        else gson.fromJson<List<ChatMessage>>(raw, object : TypeToken<List<ChatMessage>>() {}.type).orEmpty()
    }.getOrDefault(emptyList())

    private fun loadProfile(): UserProfile = runCatching {
        val raw = vault.getString(KEY_PROFILE, "")
        if (raw.isBlank()) UserProfile()
        else gson.fromJson(raw, UserProfile::class.java) ?: UserProfile()
    }.getOrDefault(UserProfile())

    private fun loadKnowledgeDocs(): List<KnowledgeDoc> = runCatching {
        val raw = vault.getString(KEY_KB_DOCS, "")
        if (raw.isBlank()) emptyList()
        else gson.fromJson<List<KnowledgeDoc>>(raw, object : TypeToken<List<KnowledgeDoc>>() {}.type).orEmpty()
    }.getOrDefault(emptyList())

    private companion object {
        const val KEY_MESSAGES = "adv_chat_messages"
        const val KEY_SUMMARY = "adv_chat_summary"
        const val KEY_PROFILE = "adv_user_profile"
        const val KEY_KB_DOCS = "adv_knowledge_docs"
        const val MAX_SHORT_TERM_MESSAGES = 40
        val TOKEN_CLEAN_REGEX = Regex("[^a-z0-9\\s]")
        val TOKEN_WS_REGEX = Regex("\\s+")
    }
}
