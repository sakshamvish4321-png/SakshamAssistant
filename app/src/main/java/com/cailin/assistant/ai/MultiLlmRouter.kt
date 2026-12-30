package com.cailin.assistant.ai

import android.util.Base64
import com.cailin.assistant.data.AiRoutingMode
import com.cailin.assistant.data.ApiKeyStore
import com.cailin.assistant.data.LlmProviderStore
import com.cailin.assistant.data.LlmProviderType
import com.cailin.assistant.data.LlmRouterConfig
import com.cailin.assistant.engine.CailinHttpClients
import com.cailin.assistant.engine.NetworkMonitor
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class ChatTurnInput(
    val role: String,
    val text: String
)

data class MediaAttachmentPayload(
    val mimeType: String,
    val bytes: ByteArray,
    val displayName: String = ""
)

data class LlmReply(
    val ok: Boolean,
    val text: String,
    val providerUsed: LlmProviderType,
    val modelUsed: String,
    val latencyMs: Long,
    val usedFallback: Boolean = false,
    val error: String = ""
)

/**
 * Cloud Multi-LLM Router with Smart Model Selection, Reasoning Mode,
 * Multimodal payloads, and Automatic Provider Failover (local llama.cpp LLM removed).
 */
class MultiLlmRouter(
    private val apiKeyStore: ApiKeyStore,
    private val providerStore: LlmProviderStore,
    private val networkMonitor: NetworkMonitor
) {
    private val http
        get() = CailinHttpClients.llmRest

    suspend fun generate(
        prompt: String,
        systemPrompt: String,
        history: List<ChatTurnInput> = emptyList(),
        attachments: List<MediaAttachmentPayload> = emptyList(),
        forceReasoning: Boolean? = null
    ): LlmReply = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val cfg = providerStore.current()
        val online = networkMonitor.isCurrentlyOnline()
        val useReasoning = forceReasoning ?: (cfg.reasoningMode ||
            cfg.routingMode == AiRoutingMode.PREFER_REASONING ||
            looksComplex(prompt))

        if (!online) {
            return@withContext fail(
                LlmProviderType.GEMINI,
                "offline",
                started,
                "Device is offline. Connect to internet for AI responses."
            )
        }

        val candidates = buildCandidateChain(cfg, attachments.isNotEmpty())
        if (candidates.isEmpty()) {
            return@withContext fail(
                LlmProviderType.GEMINI,
                "none",
                started,
                "Add a Gemini, OpenAI, or Claude API key in Settings."
            )
        }

        val effectiveSystem = if (useReasoning) {
            "$systemPrompt\n\nREASONING MODE: Think carefully step by step and give a clear, accurate final answer."
        } else {
            systemPrompt
        }

        var lastErr = ""
        candidates.forEachIndexed { index, provider ->
            val attempt = when (provider) {
                LlmProviderType.GEMINI -> callGemini(
                    prompt = prompt,
                    systemPrompt = effectiveSystem,
                    history = history,
                    attachments = attachments,
                    model = if (useReasoning) cfg.geminiReasoningModel else cfg.geminiFastModel,
                    startedAt = started
                )
                LlmProviderType.OPENAI -> callOpenAiCompatible(
                    baseUrl = "https://api.openai.com/v1",
                    apiKey = providerStore.getOpenAiKey(),
                    model = cfg.openaiModel,
                    provider = LlmProviderType.OPENAI,
                    prompt = prompt,
                    systemPrompt = effectiveSystem,
                    history = history,
                    attachments = attachments,
                    startedAt = started
                )
                LlmProviderType.CUSTOM_OPENAI -> callOpenAiCompatible(
                    baseUrl = cfg.customBaseUrl,
                    apiKey = providerStore.getCustomKey(),
                    model = cfg.customModel,
                    provider = LlmProviderType.CUSTOM_OPENAI,
                    prompt = prompt,
                    systemPrompt = effectiveSystem,
                    history = history,
                    attachments = attachments,
                    startedAt = started
                )
                LlmProviderType.ANTHROPIC -> callAnthropic(
                    apiKey = providerStore.getAnthropicKey(),
                    model = cfg.anthropicModel,
                    prompt = prompt,
                    systemPrompt = effectiveSystem,
                    history = history,
                    startedAt = started
                )
            }
            if (attempt.ok) {
                return@withContext attempt.copy(usedFallback = index > 0)
            }
            lastErr = attempt.error
        }

        fail(
            candidates.first(),
            "unavailable",
            started,
            lastErr.ifBlank { "All AI providers failed." }
        )
    }

    private fun buildCandidateChain(cfg: LlmRouterConfig, hasMedia: Boolean): List<LlmProviderType> {
        val hasGemini = apiKeyStore.getKey().isNotBlank()
        val hasOpenAi = providerStore.getOpenAiKey().isNotBlank()
        val hasAnthropic = providerStore.getAnthropicKey().isNotBlank()
        val hasCustom = cfg.customBaseUrl.isNotBlank() && cfg.customModel.isNotBlank()

        val onlineList = mutableListOf<LlmProviderType>()
        if (hasMedia && hasGemini) {
            onlineList.add(LlmProviderType.GEMINI)
        }
        fun addIfConfigured(p: LlmProviderType) {
            if (p in onlineList) return
            val ready = when (p) {
                LlmProviderType.GEMINI -> hasGemini
                LlmProviderType.OPENAI -> hasOpenAi
                LlmProviderType.ANTHROPIC -> hasAnthropic
                LlmProviderType.CUSTOM_OPENAI -> hasCustom
            }
            if (ready) onlineList.add(p)
        }
        addIfConfigured(cfg.preferredProvider)
        addIfConfigured(LlmProviderType.GEMINI)
        addIfConfigured(LlmProviderType.OPENAI)
        addIfConfigured(LlmProviderType.ANTHROPIC)
        addIfConfigured(LlmProviderType.CUSTOM_OPENAI)
        return onlineList
    }

    private fun looksComplex(prompt: String): Boolean {
        val lower = prompt.lowercase()
        val cues = listOf(
            "debug", "stacktrace", "architecture", "algorithm", "refactor", "prove",
            "compare", "analyze", "step by step", "plan", "kotlin", "python", "sql"
        )
        return prompt.length > 260 || cues.any { lower.contains(it) }
    }

    private fun callGemini(
        prompt: String,
        systemPrompt: String,
        history: List<ChatTurnInput>,
        attachments: List<MediaAttachmentPayload>,
        model: String,
        startedAt: Long
    ): LlmReply {
        val key = apiKeyStore.getKey()
        if (key.isBlank()) return fail(LlmProviderType.GEMINI, model, startedAt, "Gemini API key not set.")
        val cleanModel = model.removePrefix("models/")
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent?key=$key"

        val contents = JsonArray()
        history.takeLast(12).forEach { turn ->
            contents.add(JsonObject().apply {
                addProperty("role", if (turn.role == "assistant") "model" else "user")
                add("parts", JsonArray().apply {
                    add(JsonObject().apply { addProperty("text", turn.text) })
                })
            })
        }

        val userParts = JsonArray().apply {
            attachments.forEach { att ->
                add(JsonObject().apply {
                    add("inlineData", JsonObject().apply {
                        addProperty("mimeType", att.mimeType)
                        addProperty("data", Base64.encodeToString(att.bytes, Base64.NO_WRAP))
                    })
                })
            }
            add(JsonObject().apply { addProperty("text", prompt) })
        }
        contents.add(JsonObject().apply {
            addProperty("role", "user")
            add("parts", userParts)
        })

        val bodyJson = JsonObject().apply {
            add("systemInstruction", JsonObject().apply {
                add("parts", JsonArray().apply {
                    add(JsonObject().apply { addProperty("text", systemPrompt) })
                })
            })
            add("contents", contents)
        }

        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = extractApiError(raw)
                    return@use fail(
                        LlmProviderType.GEMINI,
                        cleanModel,
                        startedAt,
                        if (detail.isNotBlank()) "Gemini HTTP ${resp.code}: $detail" else "Gemini HTTP ${resp.code}"
                    )
                }
                val root = JsonParser.parseString(raw).asJsonObject
                val text = root.getAsJsonArray("candidates")
                    ?.firstOrNull()?.asJsonObject
                    ?.getAsJsonObject("content")
                    ?.getAsJsonArray("parts")
                    ?.mapNotNull { it.asJsonObject.get("text")?.asString }
                    ?.joinToString("")
                    ?.trim()
                    .orEmpty()
                if (text.isEmpty()) {
                    fail(LlmProviderType.GEMINI, cleanModel, startedAt, "Empty Gemini response.")
                } else {
                    LlmReply(true, text, LlmProviderType.GEMINI, cleanModel, System.currentTimeMillis() - startedAt)
                }
            }
        }.getOrElse {
            fail(LlmProviderType.GEMINI, cleanModel, startedAt, it.message ?: "Gemini request error.")
        }
    }

    private fun callOpenAiCompatible(
        baseUrl: String,
        apiKey: String,
        model: String,
        provider: LlmProviderType,
        prompt: String,
        systemPrompt: String,
        history: List<ChatTurnInput>,
        attachments: List<MediaAttachmentPayload>,
        startedAt: Long
    ): LlmReply {
        if (baseUrl.isBlank() || apiKey.isBlank() || model.isBlank()) {
            return fail(provider, model, startedAt, "${provider.label} credentials missing.")
        }
        val messages = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("role", "system")
                addProperty("content", systemPrompt)
            })
            history.takeLast(12).forEach { turn ->
                add(JsonObject().apply {
                    addProperty("role", if (turn.role == "assistant") "assistant" else "user")
                    addProperty("content", turn.text)
                })
            }
            val images = attachments.filter { it.mimeType.startsWith("image/") }
            if (images.isEmpty()) {
                add(JsonObject().apply {
                    addProperty("role", "user")
                    addProperty("content", prompt)
                })
            } else {
                val contentArr = JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("type", "text")
                        addProperty("text", prompt)
                    })
                    images.forEach { img ->
                        val b64 = Base64.encodeToString(img.bytes, Base64.NO_WRAP)
                        add(JsonObject().apply {
                            addProperty("type", "image_url")
                            add("image_url", JsonObject().apply {
                                addProperty("url", "data:${img.mimeType};base64,$b64")
                            })
                        })
                    }
                }
                add(JsonObject().apply {
                    addProperty("role", "user")
                    add("content", contentArr)
                })
            }
        }
        val payload = JsonObject().apply {
            addProperty("model", model)
            add("messages", messages)
        }
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = extractApiError(raw)
                    return@use fail(
                        provider,
                        model,
                        startedAt,
                        if (detail.isNotBlank()) "${provider.label} HTTP ${resp.code}: $detail" else "${provider.label} HTTP ${resp.code}"
                    )
                }
                val root = JsonParser.parseString(raw).asJsonObject
                val text = root.getAsJsonArray("choices")
                    ?.firstOrNull()?.asJsonObject
                    ?.getAsJsonObject("message")
                    ?.get("content")?.asString
                    ?.trim()
                    .orEmpty()
                if (text.isEmpty()) {
                    fail(provider, model, startedAt, "Empty response.")
                } else {
                    LlmReply(true, text, provider, model, System.currentTimeMillis() - startedAt)
                }
            }
        }.getOrElse { fail(provider, model, startedAt, it.message ?: "Request failed.") }
    }

    private fun callAnthropic(
        apiKey: String,
        model: String,
        prompt: String,
        systemPrompt: String,
        history: List<ChatTurnInput>,
        startedAt: Long
    ): LlmReply {
        if (apiKey.isBlank()) return fail(LlmProviderType.ANTHROPIC, model, startedAt, "Anthropic key missing.")
        val messages = JsonArray().apply {
            history.takeLast(12).forEach { turn ->
                add(JsonObject().apply {
                    addProperty("role", if (turn.role == "assistant") "assistant" else "user")
                    addProperty("content", turn.text)
                })
            }
            add(JsonObject().apply {
                addProperty("role", "user")
                addProperty("content", prompt)
            })
        }
        val payload = JsonObject().apply {
            addProperty("model", model)
            addProperty("max_tokens", 1536)
            addProperty("system", systemPrompt)
            add("messages", messages)
        }
        val req = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .addHeader("x-api-key", apiKey)
            .addHeader("anthropic-version", "2023-06-01")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = extractApiError(raw)
                    return@use fail(
                        LlmProviderType.ANTHROPIC,
                        model,
                        startedAt,
                        if (detail.isNotBlank()) "Claude HTTP ${resp.code}: $detail" else "Claude HTTP ${resp.code}"
                    )
                }
                val root = JsonParser.parseString(raw).asJsonObject
                val text = root.getAsJsonArray("content")
                    ?.mapNotNull { it.asJsonObject.get("text")?.asString }
                    ?.joinToString("")
                    ?.trim()
                    .orEmpty()
                if (text.isEmpty()) {
                    fail(LlmProviderType.ANTHROPIC, model, startedAt, "Empty Claude response.")
                } else {
                    LlmReply(true, text, LlmProviderType.ANTHROPIC, model, System.currentTimeMillis() - startedAt)
                }
            }
        }.getOrElse { fail(LlmProviderType.ANTHROPIC, model, startedAt, it.message ?: "Claude request failed.") }
    }

    private fun extractApiError(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching {
            val obj = JsonParser.parseString(raw).asJsonObject
            val errObj = obj.getAsJsonObject("error")
            val msg = errObj?.get("message")?.asString
                ?: obj.get("message")?.asString
                ?: ""
            msg.trim().take(160)
        }.getOrDefault("")
    }

    private fun fail(provider: LlmProviderType, model: String, startedAt: Long, error: String) =
        LlmReply(false, "", provider, model, System.currentTimeMillis() - startedAt, error = error)
}
