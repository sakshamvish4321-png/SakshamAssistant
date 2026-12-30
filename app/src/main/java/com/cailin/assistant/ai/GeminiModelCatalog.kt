package com.cailin.assistant.ai

import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.engine.CailinHttpClients
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

data class GeminiCatalogResult(
    val ok: Boolean,
    val liveModels: List<String> = emptyList(),
    val textModels: List<String> = emptyList(),
    val error: String = ""
)

/**
 * Fetches available Gemini models dynamically from the Google Generative Language API
 * so users are never locked to a hardcoded model ID.
 */
object GeminiModelCatalog {

    suspend fun fetchModels(apiKey: String): GeminiCatalogResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext GeminiCatalogResult(
                ok = false,
                liveModels = CailinConstants.GEMINI_LIVE_MODEL_PRESETS,
                textModels = (CailinConstants.GEMINI_FAST_MODEL_PRESETS + CailinConstants.GEMINI_REASONING_MODEL_PRESETS).distinct(),
                error = "Add Gemini API key first to fetch live models."
            )
        }
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=100&key=$cleanKey")
            .get()
            .build()

        runCatching {
            CailinHttpClients.llmRest.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use GeminiCatalogResult(
                        ok = false,
                        liveModels = CailinConstants.GEMINI_LIVE_MODEL_PRESETS,
                        textModels = (CailinConstants.GEMINI_FAST_MODEL_PRESETS + CailinConstants.GEMINI_REASONING_MODEL_PRESETS).distinct(),
                        error = "HTTP ${resp.code} fetching models"
                    )
                }
                parseModelsResponse(raw)
            }
        }.getOrElse { err ->
            GeminiCatalogResult(
                ok = false,
                liveModels = CailinConstants.GEMINI_LIVE_MODEL_PRESETS,
                textModels = (CailinConstants.GEMINI_FAST_MODEL_PRESETS + CailinConstants.GEMINI_REASONING_MODEL_PRESETS).distinct(),
                error = err.message ?: "Network error"
            )
        }
    }

    internal fun parseModelsResponse(rawJson: String): GeminiCatalogResult {
        val root = runCatching { JsonParser.parseString(rawJson).asJsonObject }.getOrNull()
            ?: return GeminiCatalogResult(ok = false, error = "Invalid model catalog response")

        val modelsArr = root.getAsJsonArray("models")
            ?: return GeminiCatalogResult(ok = false, error = "No models returned")

        val live = linkedSetOf<String>()
        val text = linkedSetOf<String>()

        for (el in modelsArr) {
            if (!el.isJsonObject) continue
            val obj = el.asJsonObject
            val fullName = obj.get("name")?.asString?.trim().orEmpty()
            if (fullName.isEmpty()) continue

            val methods = obj.getAsJsonArray("supportedGenerationMethods")
                ?.mapNotNull { runCatching { it.asString }.getOrNull() }
                .orEmpty()

            if (methods.any { it.equals("bidiGenerateContent", ignoreCase = true) } ||
                fullName.contains("live", ignoreCase = true) ||
                fullName.contains("native-audio", ignoreCase = true)
            ) {
                live.add(CailinConstants.normalizeGeminiLiveModel(fullName))
            }

            if (methods.any { it.equals("generateContent", ignoreCase = true) } &&
                !fullName.contains("embedding", ignoreCase = true) &&
                !fullName.contains("imagen", ignoreCase = true)
            ) {
                text.add(fullName.removePrefix("models/"))
            }
        }

        // Merge curated presets in case preview/live models are hidden from list endpoint
        val mergedLive = (live + CailinConstants.GEMINI_LIVE_MODEL_PRESETS).distinct()
        val mergedText = (text + CailinConstants.GEMINI_FAST_MODEL_PRESETS + CailinConstants.GEMINI_REASONING_MODEL_PRESETS).distinct()

        return GeminiCatalogResult(
            ok = true,
            liveModels = mergedLive,
            textModels = mergedText
        )
    }
}
