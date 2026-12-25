package com.cailin.assistant.ai

import android.util.Base64
import com.cailin.assistant.data.AiRoutingMode
import com.cailin.assistant.data.ApiKeyStore
import com.cailin.assistant.data.LlmProviderStore
import com.cailin.assistant.data.LlmProviderType
import com.cailin.assistant.data.LlmRouterConfig
import com.cailin.assistant.engine.NetworkMonitor
import com.cailin.assistant.llm.LocalLlmEngine
import com.cailin.assistant.llm.ModelManager
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class ChatTurnInput(
    val role: String, // "user" or "assistant"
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
 * Multi-LLM Router with Smart Model Selection, Advanced Reasoning Mode,
 * Multimodal payloads, and Automatic Online/Offline Failover.
 */
class MultiLlmRouter(
    private val apiKeyStore: ApiKeyStore,
    private val providerStore: LlmProviderStore,
    private val networkMonitor: NetworkMonitor,
    private val localLlmEngine: LocalLlmEngine,
    private val modelManager: ModelManager
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun generate(
        prompt: String,
        systemPrompt: String,
        history: List<ChatTurnInput> = emptyList(),
        attachments: List<MediaAttachmentPayload> = emptyList(),
        forceReasoning: Boolean? = null,
        onLocalToken: ((String) -> Unit)? = null
    ): LlmReply = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val cfg = providerStore.current()
        val online = networkMonitor.isCurrentlyOnline()
        val useReasoning = forceReasoning ?: (cfg.reasoningMode ||
            cfg.routingMode == AiRoutingMode.PREFER_REASONING ||
            looksComplex(prompt))

        val candidates = buildCandidateChain(cfg, online, attachments.isNotEmpty())
        if (candidates.isEmpty()) {
            return@withContext LlmReply(
                ok = false,
                text = "",
                providerUsed = LlmProviderType.LOCAL_LLAMA,
                modelUsed = "none",
                latencyMs = System.currentTimeMillis() - started,
                error = if (online) {
                    "Add an API key in Settings or install an offline GGUF model."
                } else {
                    "Device is offline and no local GGUF model is installed."
                }
            )
        }

        val effectiveSystem = if (useReasoning) {
            "$systemPrompt\n\nREASONING MODE: Think carefully step by step, verify edge cases, and give a clear structured final answer."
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
                LlmProviderType.LOCAL_LLAMA -> callLocalLlama(
                    prompt = prompt,
                    systemPrompt = effectiveSystem,
                    cfg = cfg,
                    onToken = onLocalToken,
                    startedAt = started
                )
            }
            if (attempt.ok) {
                return@withContext attempt.copy(usedFallback = index > 0)
            }
            lastErr = attempt.error
        }

        LlmReply(
            ok = false,
            text = "",
            providerUsed = candidates.first(),
            modelUsed = "unavailable",
            latencyMs = System.currentTimeMillis() - started,
            error = lastErr.ifBlank { "All AI providers failed." }
        )
    }

    private fun buildCandidateChain(
        cfg: LlmRouterConfig,
        online: Boolean,
        hasMedia: Boolean
    ): List<LlmProviderType> {
        val localReady = modelManager.isModelInstalled() || localLlmEngine.isLoaded()
        val hasGemini = apiKeyStore.getKey().isNotBlank()
        val hasOpenAi = providerStore.getOpenAiKey().isNotBlank()
        val hasAnthropic = providerStore.getAnthropicKey().isNotBlank()
        val hasCustom = cfg.customBaseUrl.isNotBlank() && cfg.customModel.isNotBlank()

        if (cfg.routingMode == AiRoutingMode.LOCAL_ONLY) {
            return if (localReady) listOf(LlmProviderType.LOCAL_LLAMA) else emptyList()
        }

        val onlineList = mutableListOf<LlmProviderType>()
        if (online) {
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
                    LlmProviderType.LOCAL_LLAMA -> false
                }
                if (ready) onlineList.add(p)
            }
            addIfConfigured(cfg.preferredProvider)
            addIfConfigured(LlmProviderType.GEMINI)
            addIfConfigured(LlmProviderType.OPENAI)
            addIfConfigured(LlmProviderType.ANTHROPIC)
            addIfConfigured(LlmProviderType.CUSTOM_OPENAI)
        }

        if (cfg.routingMode != AiRoutingMode.ONLINE_ONLY && localReady) {
            onlineList.add(LlmProviderType.LOCAL_LLAMA)
        }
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
        if (key.isBlank()) {
            return fail(LlmProviderType.GEMINI, model, startedAt, "Gemini API key not set.")
        }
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
                    return@use fail(LlmProviderType.GEMINI, cleanModel, startedAt, "Gemini HTTP ${resp.code}")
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
                    return@use fail(provider, model, startedAt, "${provider.label} HTTP ${resp.code}")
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
        if (apiKey.isBlank()) {
            return fail(LlmProviderType.ANTHROPIC, model, startedAt, "Anthropic key missing.")
        }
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
                    return@use fail(LlmProviderType.ANTHROPIC, model, startedAt, "Claude HTTP ${resp.code}")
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

    private suspend fun callLocalLlama(
        prompt: String,
        systemPrompt: String,
        cfg: LlmRouterConfig,
        onToken: ((String) -> Unit)?,
        startedAt: Long
    ): LlmReply {
        val modelFile = modelManager.getModelFile(cfg.activeLocalModelFile)
            ?: return fail(LlmProviderType.LOCAL_LLAMA, "local", startedAt, "No local GGUF model installed.")

        val loaded = localLlmEngine.loadModel(
            modelFile = modelFile,
            systemPrompt = systemPrompt,
            contextSize = cfg.localContextSize,
            threadCount = cfg.localThreads
        )
        if (!loaded) {
            return fail(
                LlmProviderType.LOCAL_LLAMA,
                modelFile.name,
                startedAt,
                localLlmEngine.lastError.value ?: "Failed to load local GGUF model."
            )
        }
        val result = localLlmEngine.generateReply(
            userMessage = prompt,
            maxTokens = 512
        ) { token -> onToken?.invoke(token) }
        val reply = result.getOrElse {
            return fail(
                LlmProviderType.LOCAL_LLAMA,
                modelFile.name,
                startedAt,
                it.message ?: "Local inference failed."
            )
        }
        return if (reply.isBlank()) {
            fail(LlmProviderType.LOCAL_LLAMA, modelFile.name, startedAt, "Local model produced empty output.")
        } else {
            LlmReply(true, reply.trim(), LlmProviderType.LOCAL_LLAMA, modelFile.name, System.currentTimeMillis() - startedAt)
        }
    }

    private fun fail(provider: LlmProviderType, model: String, startedAt: Long, error: String) =
        LlmReply(false, "", provider, model, System.currentTimeMillis() - startedAt, error = error)
}
