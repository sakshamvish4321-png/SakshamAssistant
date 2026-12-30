package com.cailin.assistant.live

import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.engine.CailinHttpClients
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * WebSocket transport for Gemini Live BidiGenerateContent.
 * Handles both text and binary UTF-8 frames and preserves HTTP/close codes.
 */
class GeminiLiveClient(
    private val onEvent: (LiveEvent) -> Unit
) {
    private var socket: WebSocket? = null

    fun connect(apiKey: String, setupJson: String) {
        close()
        val url = "${CailinConstants.WS_BASE_URL}?key=$apiKey"
        val request = Request.Builder().url(url).build()

        socket = sharedClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(setupJson)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                dispatchJson(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                // Gemini Live sends UTF-8 JSON inside binary frames.
                dispatchJson(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                val safeReason = reason.take(60)
                webSocket.close(code, null)
                onEvent(LiveEvent.Closed(code, safeReason))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onEvent(LiveEvent.Closed(code, reason.take(60)))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code
                val msg = if (code != null) {
                    "ws error $code"
                } else {
                    "ws failed"
                }
                onEvent(LiveEvent.Failure(msg))
            }
        })
    }

    private fun dispatchJson(raw: String) {
        val events = LiveProtocol.parseServerMessage(raw)
        for (event in events) {
            onEvent(event)
        }
    }

    fun sendJson(json: String): Boolean = socket?.send(json) ?: false

    fun close() {
        val current = socket
        socket = null
        runCatching { current?.close(1000, "done") }
    }

    companion object {
        private val sharedClient
            get() = CailinHttpClients.liveWebSocket

        suspend fun testConnection(
            apiKey: String,
            modelId: String = CailinConstants.DEFAULT_GEMINI_LIVE_MODEL
        ): Boolean = testConnectionDetailed(apiKey, modelId).first

        suspend fun testConnectionDetailed(
            apiKey: String,
            modelId: String = CailinConstants.DEFAULT_GEMINI_LIVE_MODEL
        ): Pair<Boolean, String> {
            if (apiKey.isBlank()) return false to "API key is empty"
            val normalizedModel = CailinConstants.normalizeGeminiLiveModel(modelId)
            val result = CompletableDeferred<Pair<Boolean, String>>()
            val startedMs = System.currentTimeMillis()
            val client = GeminiLiveClient { event ->
                when (event) {
                    is LiveEvent.SetupComplete -> {
                        val ms = System.currentTimeMillis() - startedMs
                        result.complete(true to "OK · $normalizedModel (${ms}ms)")
                    }
                    is LiveEvent.Closed -> if (!result.isCompleted) {
                        val reason = event.reason.ifBlank { "code ${event.code}" }
                        result.complete(false to "Closed (${event.code}): $reason")
                    }
                    is LiveEvent.Failure -> if (!result.isCompleted) {
                        result.complete(false to event.message)
                    }
                    else -> Unit
                }
            }
            return try {
                val setup = LiveProtocol.buildSetupPayload(
                    voiceName = CailinConstants.DEFAULT_VOICE,
                    systemInstruction = "Connection check.",
                    includeTools = false,
                    modelId = normalizedModel
                )
                client.connect(apiKey.trim(), setup)
                withTimeoutOrNull(CailinConstants.KEY_TEST_TIMEOUT_MS) {
                    result.await()
                } ?: (false to "Timed out connecting to $normalizedModel")
            } finally {
                client.close()
            }
        }
    }
}
