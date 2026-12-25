package com.cailin.assistant.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AiRoutingMode(val label: String) {
    AUTO_SMART("smart auto"),
    PREFER_FAST("fast"),
    PREFER_REASONING("reasoning"),
    ONLINE_ONLY("online only"),
    LOCAL_ONLY("offline local")
}

enum class VoiceEnginePolicy(val label: String) {
    AUTO_SWITCH("auto online/offline"),
    ONLINE_LIVE("gemini live"),
    OFFLINE_LOCAL("offline voice")
}

enum class LlmProviderType(val label: String) {
    GEMINI("gemini"),
    OPENAI("openai"),
    ANTHROPIC("claude"),
    CUSTOM_OPENAI("custom endpoint"),
    LOCAL_LLAMA("local llama.cpp")
}

data class LlmRouterConfig(
    val routingMode: AiRoutingMode = AiRoutingMode.AUTO_SMART,
    val voiceEnginePolicy: VoiceEnginePolicy = VoiceEnginePolicy.AUTO_SWITCH,
    val preferredProvider: LlmProviderType = LlmProviderType.GEMINI,
    val reasoningMode: Boolean = false,
    val geminiFastModel: String = "gemini-2.5-flash",
    val geminiReasoningModel: String = "gemini-2.5-pro",
    val openaiModel: String = "gpt-4o-mini",
    val anthropicModel: String = "claude-sonnet-4-20250514",
    val customBaseUrl: String = "",
    val customModel: String = "",
    val activeLocalModelFile: String = CailinConstants.LOCAL_MODEL_FILENAME,
    val localContextSize: Int = CailinConstants.DEFAULT_LOCAL_CONTEXT_SIZE,
    val localThreads: Int = CailinConstants.DEFAULT_LOCAL_THREADS
)

/**
 * Encrypted configuration store for Multi-LLM providers, API keys (OpenAI/Anthropic/Custom/GitHub),
 * smart routing policy, and local llama.cpp runtime settings.
 */
class LlmProviderStore(private val vault: EncryptedVault) {

    private val _config = MutableStateFlow(load())
    val config: StateFlow<LlmRouterConfig> = _config.asStateFlow()

    fun current(): LlmRouterConfig = _config.value

    fun setRoutingMode(mode: AiRoutingMode) = update {
        vault.putString(KEY_ROUTING_MODE, mode.name)
        it.copy(routingMode = mode)
    }

    fun setVoiceEnginePolicy(policy: VoiceEnginePolicy) = update {
        vault.putString(KEY_VOICE_POLICY, policy.name)
        it.copy(voiceEnginePolicy = policy)
    }

    fun setPreferredProvider(provider: LlmProviderType) = update {
        vault.putString(KEY_PREFERRED_PROVIDER, provider.name)
        it.copy(preferredProvider = provider)
    }

    fun setReasoningMode(enabled: Boolean) = update {
        vault.putBoolean(KEY_REASONING_MODE, enabled)
        it.copy(reasoningMode = enabled)
    }

    fun setGeminiModels(fast: String, reasoning: String) = update {
        val f = fast.trim().ifEmpty { "gemini-2.5-flash" }
        val r = reasoning.trim().ifEmpty { "gemini-2.5-pro" }
        vault.putString(KEY_GEMINI_FAST, f)
        vault.putString(KEY_GEMINI_REASONING, r)
        it.copy(geminiFastModel = f, geminiReasoningModel = r)
    }

    fun setOpenAiConfig(apiKey: String?, model: String?) {
        if (apiKey != null) vault.putString(KEY_OPENAI_API, apiKey.trim())
        if (model != null) {
            val clean = model.trim().ifEmpty { "gpt-4o-mini" }
            vault.putString(KEY_OPENAI_MODEL, clean)
            update { it.copy(openaiModel = clean) }
        }
    }

    fun setAnthropicConfig(apiKey: String?, model: String?) {
        if (apiKey != null) vault.putString(KEY_ANTHROPIC_API, apiKey.trim())
        if (model != null) {
            val clean = model.trim().ifEmpty { "claude-sonnet-4-20250514" }
            vault.putString(KEY_ANTHROPIC_MODEL, clean)
            update { it.copy(anthropicModel = clean) }
        }
    }

    fun setCustomEndpointConfig(baseUrl: String?, apiKey: String?, model: String?) {
        if (apiKey != null) vault.putString(KEY_CUSTOM_API, apiKey.trim())
        update { cur ->
            val nextUrl = (baseUrl ?: cur.customBaseUrl).trim().trimEnd('/')
            val nextModel = (model ?: cur.customModel).trim()
            vault.putString(KEY_CUSTOM_URL, nextUrl)
            vault.putString(KEY_CUSTOM_MODEL, nextModel)
            cur.copy(customBaseUrl = nextUrl, customModel = nextModel)
        }
    }

    fun setLocalRuntime(modelFileName: String? = null, contextSize: Int? = null, threads: Int? = null) =
        update { cur ->
            val nextFile = (modelFileName ?: cur.activeLocalModelFile).trim()
                .ifEmpty { CailinConstants.LOCAL_MODEL_FILENAME }
            val nextCtx = (contextSize ?: cur.localContextSize).coerceIn(512, 8192)
            val nextThreads = (threads ?: cur.localThreads).coerceIn(1, 8)
            vault.putString(KEY_LOCAL_FILE, nextFile)
            vault.putInt(KEY_LOCAL_CTX, nextCtx)
            vault.putInt(KEY_LOCAL_THREADS, nextThreads)
            cur.copy(
                activeLocalModelFile = nextFile,
                localContextSize = nextCtx,
                localThreads = nextThreads
            )
        }

    fun getOpenAiKey(): String = vault.getString(KEY_OPENAI_API, "")
    fun getAnthropicKey(): String = vault.getString(KEY_ANTHROPIC_API, "")
    fun getCustomKey(): String = vault.getString(KEY_CUSTOM_API, "")

    fun setGitHubToken(token: String) = vault.putString(KEY_GITHUB_TOKEN, token.trim())
    fun getGitHubToken(): String = vault.getString(KEY_GITHUB_TOKEN, "")

    private fun load(): LlmRouterConfig {
        val routing = AiRoutingMode.entries.firstOrNull {
            it.name == vault.getString(KEY_ROUTING_MODE, AiRoutingMode.AUTO_SMART.name)
        } ?: AiRoutingMode.AUTO_SMART
        val voicePol = VoiceEnginePolicy.entries.firstOrNull {
            it.name == vault.getString(KEY_VOICE_POLICY, VoiceEnginePolicy.AUTO_SWITCH.name)
        } ?: VoiceEnginePolicy.AUTO_SWITCH
        val prefProv = LlmProviderType.entries.firstOrNull {
            it.name == vault.getString(KEY_PREFERRED_PROVIDER, LlmProviderType.GEMINI.name)
        } ?: LlmProviderType.GEMINI

        return LlmRouterConfig(
            routingMode = routing,
            voiceEnginePolicy = voicePol,
            preferredProvider = prefProv,
            reasoningMode = vault.getBoolean(KEY_REASONING_MODE, false),
            geminiFastModel = vault.getString(KEY_GEMINI_FAST, "gemini-2.5-flash"),
            geminiReasoningModel = vault.getString(KEY_GEMINI_REASONING, "gemini-2.5-pro"),
            openaiModel = vault.getString(KEY_OPENAI_MODEL, "gpt-4o-mini"),
            anthropicModel = vault.getString(KEY_ANTHROPIC_MODEL, "claude-sonnet-4-20250514"),
            customBaseUrl = vault.getString(KEY_CUSTOM_URL, ""),
            customModel = vault.getString(KEY_CUSTOM_MODEL, ""),
            activeLocalModelFile = vault.getString(KEY_LOCAL_FILE, CailinConstants.LOCAL_MODEL_FILENAME),
            localContextSize = vault.getInt(KEY_LOCAL_CTX, CailinConstants.DEFAULT_LOCAL_CONTEXT_SIZE),
            localThreads = vault.getInt(KEY_LOCAL_THREADS, CailinConstants.DEFAULT_LOCAL_THREADS)
        )
    }

    private inline fun update(block: (LlmRouterConfig) -> LlmRouterConfig) {
        _config.value = block(_config.value)
    }

    private companion object {
        const val KEY_ROUTING_MODE = "llm_routing_mode"
        const val KEY_VOICE_POLICY = "llm_voice_policy"
        const val KEY_PREFERRED_PROVIDER = "llm_preferred_provider"
        const val KEY_REASONING_MODE = "llm_reasoning_mode"
        const val KEY_GEMINI_FAST = "llm_gemini_fast"
        const val KEY_GEMINI_REASONING = "llm_gemini_reasoning"
        const val KEY_OPENAI_API = "llm_openai_api_key"
        const val KEY_OPENAI_MODEL = "llm_openai_model"
        const val KEY_ANTHROPIC_API = "llm_anthropic_api_key"
        const val KEY_ANTHROPIC_MODEL = "llm_anthropic_model"
        const val KEY_CUSTOM_API = "llm_custom_api_key"
        const val KEY_CUSTOM_URL = "llm_custom_base_url"
        const val KEY_CUSTOM_MODEL = "llm_custom_model"
        const val KEY_LOCAL_FILE = "llm_local_model_file"
        const val KEY_LOCAL_CTX = "llm_local_ctx"
        const val KEY_LOCAL_THREADS = "llm_local_threads"
        const val KEY_GITHUB_TOKEN = "dev_github_pat"
    }
}
