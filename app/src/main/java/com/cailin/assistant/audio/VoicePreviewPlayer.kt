package com.cailin.assistant.audio

import android.content.Context
import com.cailin.assistant.live.GeminiLiveClient
import com.cailin.assistant.live.LiveEvent
import com.cailin.assistant.live.LiveProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens a short Gemini Live session to preview a selected voice,
 * streams its reply, and closes cleanly.
 */
class VoicePreviewPlayer(
    context: Context,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private var previewJob: Job? = null

    fun preview(
        apiKey: String,
        voiceName: String,
        modelId: String = com.cailin.assistant.data.CailinConstants.DEFAULT_GEMINI_LIVE_MODEL,
        onError: (String) -> Unit
    ) {
        stop()
        if (apiKey.isBlank()) {
            onError("add your api key in settings")
            return
        }
        previewJob = scope.launch(Dispatchers.IO) {
            val router = AudioSessionRouter(appContext)
            val player = PcmPlayer(onAudioLevel = {}, onSpeakingChanged = {})
            val setupDone = CompletableDeferred<Boolean>()
            val turnDone = CompletableDeferred<Unit>()
            var failureMessage: String? = null

            val client = GeminiLiveClient(
                onEvent = { event ->
                    when (event) {
                        is LiveEvent.SetupComplete -> setupDone.complete(true)
                        is LiveEvent.AudioChunk -> player.enqueue(event.pcmBytes)
                        is LiveEvent.TurnComplete -> turnDone.complete(Unit)
                        is LiveEvent.Closed -> {
                            if (!setupDone.isCompleted) {
                                failureMessage = "closed ${event.code}"
                                setupDone.complete(false)
                            }
                            turnDone.complete(Unit)
                        }
                        is LiveEvent.Failure -> {
                            failureMessage = event.message
                            if (!setupDone.isCompleted) setupDone.complete(false)
                            turnDone.complete(Unit)
                        }
                        else -> Unit
                    }
                }
            )

            try {
                router.acquire()
                player.start()
                val setupJson = LiveProtocol.buildSetupPayload(
                    voiceName = voiceName,
                    systemInstruction = "You are Cailin. Speak naturally and follow the exact instruction.",
                    includeTools = false,
                    modelId = modelId
                )
                client.connect(apiKey, setupJson)

                val ready = withTimeoutOrNull(9_000L) { setupDone.await() } ?: false
                if (!ready) {
                    onError(failureMessage ?: "voice preview failed")
                    return@launch
                }

                client.sendJson(
                    LiveProtocol.buildUserTextTurn("Say only: Hi, this is my new voice.")
                )
                withTimeoutOrNull(10_000L) { turnDone.await() }

                val deadline = System.currentTimeMillis() + 3_000L
                while (player.isSpeaking() && System.currentTimeMillis() < deadline) {
                    delay(80)
                }
            } finally {
                client.close()
                player.stop()
                router.release()
            }
        }
    }

    fun stop() {
        previewJob?.cancel()
        previewJob = null
    }
}
