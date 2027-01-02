package com.cailin.assistant.live

import com.cailin.assistant.data.CailinConstants
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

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
        private val sharedClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()

        /**
         * Opens a real Gemini Live WebSocket, awaits setupComplete (9s timeout),
         * closes immediately, and returns true only if setup succeeded.
         */
        suspend fun testConnection(apiKey: String): Boolean {
            if (apiKey.isBlank()) return false
            val result = CompletableDeferred<Boolean>()
            val client = GeminiLiveClient { event ->
                when (event) {
                    is LiveEvent.SetupComplete -> result.complete(true)
                    is LiveEvent.Closed -> if (!result.isCompleted) result.complete(false)
                    is LiveEvent.Failure -> if (!result.isCompleted) result.complete(false)
                    else -> Unit
                }
            }
            return try {
                val setup = LiveProtocol.buildSetupPayload(
                    voiceName = CailinConstants.DEFAULT_VOICE,
                    systemInstruction = "Connection check.",
                    includeTools = false
                )
                client.connect(apiKey.trim(), setup)
                withTimeoutOrNull(CailinConstants.KEY_TEST_TIMEOUT_MS) {
                    result.await()
                } ?: false
            } finally {
                client.close()
            }
        }
    }
}
