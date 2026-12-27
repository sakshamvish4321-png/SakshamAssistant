package com.cailin.assistant.assistant

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.cailin.assistant.data.EncryptedVault
import com.cailin.assistant.tools.BlockedApps
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class MessageDraft(
    val id: String = UUID.randomUUID().toString().take(8),
    val recipientName: String,
    val recipientNumber: String,
    val body: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val openedInSmsApp: Boolean = false
)

/**
 * Prepares message drafts locally during calls without ever auto-sending messages.
 * Launching the SMS composer requires explicit user confirmation.
 */
class MessageDraftStore(private val vault: EncryptedVault) {

    private val gson = Gson()
    private val _drafts = MutableStateFlow(load())
    val drafts: StateFlow<List<MessageDraft>> = _drafts.asStateFlow()

    fun createDraft(recipientName: String, recipientNumber: String, body: String): MessageDraft? {
        val cleanBody = body.trim().take(1000)
        val cleanRecipient = recipientName.trim().ifBlank { recipientNumber.trim() }
        if (cleanBody.isEmpty() || cleanRecipient.isEmpty()) return null
        if (BlockedApps.containsLuhnCardNumber(cleanBody)) return null

        val draft = MessageDraft(
            recipientName = cleanRecipient,
            recipientNumber = recipientNumber.trim(),
            body = cleanBody
        )
        val next = (listOf(draft) + _drafts.value).take(30)
        persist(next)
        return draft
    }

    fun openDraftInMessenger(context: Context, draftId: String): Boolean {
        val draft = _drafts.value.firstOrNull { it.id == draftId } ?: return false
        val target = draft.recipientNumber.ifBlank { draft.recipientName }
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(target)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("sms_body", draft.body)
        }
        return runCatching {
            context.startActivity(intent)
            persist(_drafts.value.map { if (it.id == draftId) it.copy(openedInSmsApp = true) else it })
            true
        }.getOrDefault(false)
    }

    fun removeDraft(id: String) {
        persist(_drafts.value.filterNot { it.id == id })
    }

    private fun load(): List<MessageDraft> = runCatching {
        val raw = vault.getString(KEY_DRAFTS, "")
        if (raw.isBlank()) emptyList()
        else gson.fromJson<List<MessageDraft>>(raw, object : TypeToken<List<MessageDraft>>() {}.type).orEmpty()
    }.getOrDefault(emptyList())

    private fun persist(list: List<MessageDraft>) {
        vault.putString(KEY_DRAFTS, gson.toJson(list))
        _drafts.value = list
    }

    private companion object {
        const val KEY_DRAFTS = "cailin_message_drafts_json"
    }
}
