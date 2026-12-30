package com.cailin.assistant.live

import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.tools.ToolSchemas

data class FunctionCallPayload(
    val id: String,
    val name: String,
    val args: JsonObject
)

sealed class LiveEvent {
    data object SetupComplete : LiveEvent()
    data class AudioChunk(val pcmBytes: ByteArray) : LiveEvent()
    data class InputTranscript(val text: String) : LiveEvent()
    data class OutputTranscript(val text: String) : LiveEvent()
    data object Interrupted : LiveEvent()
    data object TurnComplete : LiveEvent()
    data class ToolCall(val calls: List<FunctionCallPayload>) : LiveEvent()
    data object GoAway : LiveEvent()
    data class Closed(val code: Int, val reason: String) : LiveEvent()
    data class Failure(val message: String) : LiveEvent()
}

/**
 * Encodes and decodes Gemini Live BidiGenerateContent JSON messages.
 */
object LiveProtocol {

    fun buildSetupPayload(
        voiceName: String,
        systemInstruction: String,
        includeTools: Boolean = true,
        includeOutputTranscription: Boolean = false,
        modelId: String = CailinConstants.DEFAULT_GEMINI_LIVE_MODEL,
        silenceDurationMs: Int = 320
    ): String {
        val root = JsonObject()
        val resolvedModel = CailinConstants.normalizeGeminiLiveModel(modelId)
        val setup = JsonObject().apply {
            addProperty("model", resolvedModel)

            val genConfig = JsonObject().apply {
                add("responseModalities", JsonArray().apply { add("AUDIO") })
                val speechConfig = JsonObject().apply {
                    add("voiceConfig", JsonObject().apply {
                        add("prebuiltVoiceConfig", JsonObject().apply {
                            addProperty("voiceName", voiceName)
                        })
                    })
                }
                add("speechConfig", speechConfig)
            }
            add("generationConfig", genConfig)

            val instruction = JsonObject().apply {
                add("parts", JsonArray().apply {
                    add(JsonObject().apply { addProperty("text", systemInstruction) })
                })
            }
            add("systemInstruction", instruction)

            add("realtimeInputConfig", JsonObject().apply {
                add("automaticActivityDetection", JsonObject().apply {
                    addProperty("disabled", false)
                    addProperty("silenceDurationMs", silenceDurationMs.coerceIn(150, 1200))
                })
            })

            add("inputAudioTranscription", JsonObject())
            if (includeOutputTranscription) {
                add("outputAudioTranscription", JsonObject())
            }

            if (includeTools) {
                add("tools", ToolSchemas.buildToolsArray())
            }
        }
        root.add("setup", setup)
        return root.toString()
    }

    fun buildAudioChunk(pcmBytes: ByteArray): String {
        val encoded = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        return buildAudioChunkFromBase64(encoded)
    }

    /**
     * Zero-JsonObject allocation fast path for 20 ms streaming PCM chunks (50 Hz).
     */
    fun buildAudioChunkFromBase64(encodedBase64: String): String {
        val prefix = "{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=${CailinConstants.MIC_SAMPLE_RATE}\",\"data\":\""
        val suffix = "\"}}}"
        return StringBuilder(prefix.length + encodedBase64.length + suffix.length)
            .append(prefix)
            .append(encodedBase64)
            .append(suffix)
            .toString()
    }

    fun buildUserTextTurn(text: String): String {
        val turn = JsonObject().apply {
            addProperty("role", "user")
            add("parts", JsonArray().apply {
                add(JsonObject().apply { addProperty("text", text) })
            })
        }
        return JsonObject().apply {
            add("clientContent", JsonObject().apply {
                add("turns", JsonArray().apply { add(turn) })
                addProperty("turnComplete", true)
            })
        }.toString()
    }

    fun buildToolResponse(responses: List<Pair<FunctionCallPayload, JsonObject>>): String {
        val array = JsonArray()
        for ((call, result) in responses) {
            array.add(JsonObject().apply {
                if (call.id.isNotEmpty()) addProperty("id", call.id)
                addProperty("name", call.name)
                add("response", result)
            })
        }
        return JsonObject().apply {
            add("toolResponse", JsonObject().apply {
                add("functionResponses", array)
            })
        }.toString()
    }

    fun parseServerMessage(rawJson: String): List<LiveEvent> {
        val root = runCatching {
            JsonParser.parseString(rawJson).asJsonObject
        }.getOrNull() ?: return emptyList()

        val events = mutableListOf<LiveEvent>()

        if (root.has("setupComplete")) {
            events.add(LiveEvent.SetupComplete)
        }
        if (root.has("goAway")) {
            events.add(LiveEvent.GoAway)
        }

        if (root.has("toolCall") && root.get("toolCall").isJsonObject) {
            val toolCall = root.getAsJsonObject("toolCall")
            val callsArray = toolCall.getAsJsonArray("functionCalls")
            if (callsArray != null) {
                val calls = mutableListOf<FunctionCallPayload>()
                for (el in callsArray) {
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    val id = obj.get("id")?.asString.orEmpty()
                    val name = obj.get("name")?.asString.orEmpty()
                    val args = if (obj.has("args") && obj.get("args").isJsonObject) {
                        obj.getAsJsonObject("args")
                    } else {
                        JsonObject()
                    }
                    if (name.isNotEmpty()) {
                        calls.add(FunctionCallPayload(id, name, args))
                    }
                }
                if (calls.isNotEmpty()) events.add(LiveEvent.ToolCall(calls))
            }
        }

        if (root.has("serverContent") && root.get("serverContent").isJsonObject) {
            val server = root.getAsJsonObject("serverContent")
            if (server.get("interrupted")?.asBoolean == true) {
                events.add(LiveEvent.Interrupted)
            }
            val inTx = server.getAsJsonObject("inputTranscription")?.get("text")?.asString?.trim().orEmpty()
            if (inTx.isNotEmpty()) {
                events.add(LiveEvent.InputTranscript(inTx))
            }
            val outTx = server.getAsJsonObject("outputTranscription")?.get("text")?.asString?.trim().orEmpty()
            if (outTx.isNotEmpty()) {
                events.add(LiveEvent.OutputTranscript(outTx))
            }
            val modelTurn = server.get("modelTurn")
            if (modelTurn != null && modelTurn.isJsonObject) {
                val parts = modelTurn.asJsonObject.getAsJsonArray("parts")
                if (parts != null) {
                    for (partEl in parts) {
                        if (!partEl.isJsonObject) continue
                        val inline = partEl.asJsonObject.get("inlineData")
                        if (inline != null && inline.isJsonObject) {
                            val inlineObj = inline.asJsonObject
                            val mime = inlineObj.get("mimeType")?.asString.orEmpty()
                            val data = inlineObj.get("data")?.asString.orEmpty()
                            if (data.isNotEmpty() && (mime.startsWith("audio/pcm") || mime.isEmpty())) {
                                val bytes = runCatching {
                                    Base64.decode(data, Base64.DEFAULT)
                                }.getOrNull()
                                if (bytes != null && bytes.isNotEmpty()) {
                                    events.add(LiveEvent.AudioChunk(bytes))
                                }
                            }
                        }
                    }
                }
            }
            if (server.get("turnComplete")?.asBoolean == true) {
                events.add(LiveEvent.TurnComplete)
            }
        }

        return events
    }
}
