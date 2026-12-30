package com.cailin.assistant.callscreening

import android.content.Context
import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.engine.CailinHttpClients
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.UUID

/**
 * Coordinates pre-call matching signal to the Python Pipecat + Exotel server,
 * real-time WebSocket streaming of live transcript / waveform / tags / quick replies / takeover,
 * and an on-device simulated dry-run screening mode for solo testing.
 */
class AiCallScreeningClient(
    private val context: Context,
    private val scope: CoroutineScope,
    private val store: AiCallScreeningStore
) {
    private val appContext = context.applicationContext
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private val _liveState = MutableStateFlow(LiveScreeningSessionState())
    val liveState: StateFlow<LiveScreeningSessionState> = _liveState.asStateFlow()

    @Volatile
    private var liveSocket: WebSocket? = null
    private var demoJob: Job? = null
    private var timerJob: Job? = null

    fun testBackendHealth(onResult: (Boolean, String) -> Unit) {
        val cfg = store.currentSettings()
        if (cfg.backendBaseUrl.isBlank()) {
            onResult(false, "Backend URL is empty")
            return
        }
        scope.launch(Dispatchers.IO) {
            val req = Request.Builder()
                .url("${cfg.backendBaseUrl}/health")
                .apply {
                    if (cfg.backendApiToken.isNotBlank()) {
                        header("Authorization", "Bearer ${cfg.backendApiToken}")
                    }
                }
                .get()
                .build()
            val outcome = runCatching {
                CailinHttpClients.llmRest.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) true to "Healthy (${resp.code}): ${body.take(120)}"
                    else false to "HTTP ${resp.code}: ${body.take(120)}"
                }
            }.getOrElse { false to "Unreachable: ${it.message}" }
            onResult(outcome.first, outcome.second)
        }
    }

    /**
     * Step 2 of Call Flow:
     * Sends caller number + timestamp + user rules to Pipecat backend BEFORE forwarding,
     * because Exotel's ForwardedFrom parameter is deprecated.
     */
    fun sendPreCallSignal(
        callerNumber: String,
        userName: String,
        language: String,
        liveModel: String = ""
    ) {
        val cfg = store.currentSettings()
        val callId = "scr_${UUID.randomUUID().toString().take(10)}"
        val nowMs = System.currentTimeMillis()

        // Start live UI state & caller card immediately.
        _liveState.value = LiveScreeningSessionState(
            callId = callId,
            callerNumber = callerNumber,
            callerLabel = callerNumber.ifBlank { "Unknown Caller" },
            isLive = true,
            isDemo = false,
            connectionStatus = "connecting to AI server...",
            tag = CallTag.UNKNOWN,
            detectedReason = "Forwarding unknown call to AI assistant...",
            waveformLevel = 0.15f,
            elapsedSec = 0,
            maxDurationSec = cfg.maxCallDurationSec,
            transcript = listOf(
                ScreeningTranscriptLine(
                    speaker = "ai",
                    text = "Forwarding call to Cailin AI (${cfg.forwardingMode.label})..."
                )
            )
        )
        AiCallScreeningNotification.showLiveCallerCard(appContext, _liveState.value)
        startElapsedTimer(cfg.maxCallDurationSec)

        if (cfg.backendBaseUrl.isBlank()) return

        connectLiveWebSocket(cfg)

        scope.launch(Dispatchers.IO) {
            val payload = JsonObject().apply {
                addProperty("call_id", callId)
                addProperty("device_id", cfg.deviceId)
                addProperty("caller_number", callerNumber)
                addProperty("caller_digits", CallScreeningRules.last10Digits(callerNumber))
                addProperty("timestamp_ms", nowMs)
                addProperty("user_name", userName)
                addProperty("language", language)
                addProperty("max_duration_sec", cfg.maxCallDurationSec)
                addProperty("auto_mute_promo", cfg.autoMutePromo)
                addProperty("allow_address_with_permission", cfg.allowAddressOnlyWithPermission)
                addProperty("custom_instructions", cfg.customInstructions)
                if (liveModel.isNotBlank()) {
                    addProperty("gemini_live_model", liveModel)
                }
            }
            val req = Request.Builder()
                .url("${cfg.backendBaseUrl}/api/v1/call-signal")
                .apply {
                    if (cfg.backendApiToken.isNotBlank()) {
                        header("Authorization", "Bearer ${cfg.backendApiToken}")
                    }
                }
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()

            runCatching {
                CailinHttpClients.llmRest.newCall(req).execute().use { resp ->
                    DiagnosticLogger.log("CallScreen", "Pre-call signal HTTP ${resp.code}")
                }
            }.onFailure { err ->
                DiagnosticLogger.log("CallScreen", "Pre-call signal failed: ${err.message}")
            }
        }
    }

    fun connectLiveWebSocket(cfg: AiCallScreeningSettings = store.currentSettings()) {
        if (cfg.backendBaseUrl.isBlank()) return
        val wsUrl = cfg.backendBaseUrl
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://") + "/ws/app-live/${cfg.deviceId}"

        liveSocket?.close(1000, "reconnect")
        val reqBuilder = Request.Builder().url(wsUrl)
        if (cfg.backendApiToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${cfg.backendApiToken}")
        }
        liveSocket = CailinHttpClients.liveWebSocket.newWebSocket(
            reqBuilder.build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    _liveState.value = _liveState.value.copy(connectionStatus = "live stream connected")
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleServerEvent(text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    _liveState.value = _liveState.value.copy(
                        connectionStatus = "stream disconnected (${t.message ?: "error"})"
                    )
                }
            }
        )
    }

    private fun handleServerEvent(raw: String) {
        val obj = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull() ?: return
        val type = obj.get("type")?.asString.orEmpty()
        val cur = _liveState.value

        when (type) {
            "transcript" -> {
                val speaker = obj.get("speaker")?.asString ?: "caller"
                val text = obj.get("text")?.asString.orEmpty()
                if (text.isBlank()) return
                val updated = cur.copy(
                    isLive = true,
                    transcript = cur.transcript + ScreeningTranscriptLine(speaker = speaker, text = text),
                    waveformLevel = if (speaker == "ai") 0.68f else 0.52f
                )
                _liveState.value = updated
                AiCallScreeningNotification.showLiveCallerCard(appContext, updated)
            }

            "audio_level" -> {
                val lvl = obj.get("level")?.asFloat?.coerceIn(0f, 1f) ?: 0f
                _liveState.value = cur.copy(waveformLevel = lvl)
            }

            "classification" -> {
                val tag = CallTag.fromLabel(obj.get("tag")?.asString)
                val reason = obj.get("reason")?.asString.orEmpty()
                val callerName = obj.get("caller_name")?.asString.orEmpty()
                val promoMuted = obj.get("promo_muted")?.asBoolean ?: cur.promoMuted
                val updated = cur.copy(
                    tag = tag,
                    detectedReason = reason.ifBlank { cur.detectedReason },
                    callerLabel = callerName.ifBlank { cur.callerLabel },
                    promoMuted = promoMuted
                )
                _liveState.value = updated
                AiCallScreeningNotification.showLiveCallerCard(appContext, updated)
            }

            "call_ended" -> {
                val summary = obj.get("summary")?.asString ?: cur.detectedReason
                val tag = obj.get("tag")?.asString?.let { CallTag.fromLabel(it) } ?: cur.tag
                val recUrl = obj.get("recording_url")?.asString.orEmpty()
                val dur = obj.get("duration_sec")?.asInt ?: cur.elapsedSec
                finishLiveSession(summary, tag, recUrl, dur)
            }
        }
    }

    fun updateCountdownStatus(callerLabel: String, secondsRemaining: Int) {
        val cur = _liveState.value
        if (cur.isLive) return
        _liveState.value = if (secondsRemaining > 0) {
            cur.copy(
                callerLabel = callerLabel.ifBlank { "Incoming Call" },
                autoAnswerCountdownSec = secondsRemaining,
                connectionStatus = "ringing · Cailin answering in ${secondsRemaining}s"
            )
        } else {
            cur.copy(
                autoAnswerCountdownSec = 0,
                connectionStatus = if (cur.connectionStatus.startsWith("ringing")) "idle" else cur.connectionStatus
            )
        }
    }

    fun beginOnDeviceSession(
        callId: String,
        callerNumber: String,
        callerLabel: String,
        initialTag: CallTag,
        status: String,
        maxDurationSec: Int
    ) {
        val state = LiveScreeningSessionState(
            callId = callId,
            callerNumber = callerNumber,
            callerLabel = callerLabel,
            isLive = true,
            isDemo = false,
            connectionStatus = status,
            tag = initialTag,
            detectedReason = status,
            waveformLevel = 0.25f,
            elapsedSec = 0,
            maxDurationSec = maxDurationSec,
            autoAnswerCountdownSec = 0,
            transcript = emptyList()
        )
        _liveState.value = state
        AiCallScreeningNotification.showLiveCallerCard(appContext, state)
        startElapsedTimer(maxDurationSec)
    }

    fun appendOnDeviceTranscript(speaker: String, chunkText: String) {
        val clean = chunkText.trim()
        if (clean.isEmpty()) return
        val cur = _liveState.value
        val existing = cur.transcript
        val last = existing.lastOrNull()
        val updatedList = if (last != null && last.speaker == speaker && last.text.length < 220) {
            val sep = if (last.text.endsWith(" ") || clean.startsWith("'") || clean.startsWith(".") || clean.startsWith(",")) "" else " "
            existing.dropLast(1) + last.copy(text = (last.text + sep + clean).trim())
        } else {
            existing + ScreeningTranscriptLine(speaker = speaker, text = clean)
        }
        val next = cur.copy(
            transcript = updatedList,
            waveformLevel = if (speaker == "ai") 0.72f else 0.56f
        )
        _liveState.value = next
        AiCallScreeningNotification.showLiveCallerCard(appContext, next)
    }

    fun updateOnDeviceWave(level: Float) {
        val cur = _liveState.value
        if (!cur.isLive) return
        _liveState.value = cur.copy(waveformLevel = level.coerceIn(0f, 1f))
    }

    fun finishOnDeviceSession(
        summary: String,
        tag: CallTag,
        durationSec: Int,
        takenOver: Boolean = false
    ) {
        finishLiveSession(
            summary = summary,
            tag = tag,
            recordingUrl = "",
            durationSec = durationSec,
            takenOver = takenOver
        )
    }

    fun sendQuickReply(replyText: String) {
        val clean = replyText.trim()
        if (clean.isEmpty()) return
        val cur = _liveState.value
        val next = cur.copy(
            transcript = cur.transcript + ScreeningTranscriptLine(speaker = "user", text = clean)
        )
        _liveState.value = next

        if (cur.isDemo) {
            scope.launch(Dispatchers.IO) {
                delay(450)
                appendTranscript("ai", "Ji, owner ne kaha hai: \"$clean\". Kya main kuch aur note karoon?")
                delay(900)
                appendTranscript("caller", "Theek hai samajh gaya, thank you!")
                delay(700)
                finishLiveSession(
                    summary = "Quick reply delivered: \"$clean\"",
                    tag = next.tag,
                    recordingUrl = "",
                    durationSec = _liveState.value.elapsedSec.coerceAtLeast(18)
                )
            }
            return
        }

        val payload = JsonObject().apply {
            addProperty("type", "quick_reply")
            addProperty("call_id", cur.callId)
            addProperty("text", clean)
        }
        liveSocket?.send(payload.toString())
    }

    fun requestTakeover() {
        val cur = _liveState.value
        val cfg = store.currentSettings()
        // Allow AI service number & caller temporarily so takeover call isn't caught in a rejection loop!
        if (cfg.aiServiceNumber.isNotBlank()) {
            store.allowTakeoverNumberTemporarily(cfg.aiServiceNumber)
        }
        if (cur.callerNumber.isNotBlank()) {
            store.allowTakeoverNumberTemporarily(cur.callerNumber)
        }
        _liveState.value = cur.copy(
            takeoverRequested = true,
            connectionStatus = "transferring call to your phone...",
            transcript = cur.transcript + ScreeningTranscriptLine(
                speaker = "user",
                text = "[Takeover requested — bridging call to your phone]"
            )
        )
        if (!cur.isDemo) {
            val payload = JsonObject().apply {
                addProperty("type", "takeover")
                addProperty("call_id", cur.callId)
            }
            liveSocket?.send(payload.toString())
        } else {
            finishLiveSession(
                summary = "Call taken over by owner from AI screening.",
                tag = cur.tag,
                recordingUrl = "",
                durationSec = cur.elapsedSec.coerceAtLeast(12),
                takenOver = true
            )
        }
    }

    fun endScreeningCall() {
        val cur = _liveState.value
        if (!cur.isLive) return
        if (!cur.isDemo) {
            val payload = JsonObject().apply {
                addProperty("type", "hangup")
                addProperty("call_id", cur.callId)
            }
            liveSocket?.send(payload.toString())
        }
        finishLiveSession(
            summary = cur.detectedReason.ifBlank { "Screening ended by user." },
            tag = cur.tag,
            recordingUrl = "",
            durationSec = cur.elapsedSec
        )
    }

    /**
     * Interactive on-device dry-run demo of the full Hinglish AI Call Screening experience
     * (Disclosure -> Name/Reason -> Live Waveform -> Tagging -> Quick Reply / Summary).
     */
    fun startDemoScreening(scenario: String = "delivery") {
        demoJob?.cancel()
        val cfg = store.currentSettings()
        val callId = "demo_${UUID.randomUUID().toString().take(8)}"
        val callerNum = if (scenario == "promo") "+919811004422" else "+919876543210"
        _liveState.value = LiveScreeningSessionState(
            callId = callId,
            callerNumber = callerNum,
            callerLabel = if (scenario == "promo") "Unknown Loan Caller" else "Unknown Delivery Caller",
            isLive = true,
            isDemo = true,
            connectionStatus = "simulated live call (on-device demo)",
            tag = CallTag.UNKNOWN,
            detectedReason = "AI greeting & recording disclosure...",
            waveformLevel = 0.45f,
            elapsedSec = 1,
            maxDurationSec = cfg.maxCallDurationSec,
            transcript = emptyList()
        )
        startElapsedTimer(cfg.maxCallDurationSec)
        AiCallScreeningNotification.showLiveCallerCard(appContext, _liveState.value)

        demoJob = scope.launch(Dispatchers.IO) {
            appendTranscript(
                "ai",
                "Namaste! Main Cailin AI assistant bol rahi hoon aur yeh call record ho rahi hai. Aapka naam aur call karne ki wajah bataiye?"
            )
            delay(1_400)
            if (!_liveState.value.isLive) return@launch
            if (scenario == "promo") {
                appendTranscript("caller", "Hello sir, main ABC Finance se bol raha hoon, aapke liye pre-approved personal loan offer hai.")
                _liveState.value = _liveState.value.copy(
                    tag = CallTag.PROMO,
                    detectedReason = "Pre-approved personal loan promotional call",
                    promoMuted = cfg.autoMutePromo,
                    waveformLevel = 0.72f
                )
                AiCallScreeningNotification.showLiveCallerCard(appContext, _liveState.value)
                delay(1_400)
                if (!_liveState.value.isLive) return@launch
                appendTranscript("ai", "Thank you, par abhi unhein loan ya promotional offer mein interest nahi hai. Have a good day!")
                delay(1_100)
                if (_liveState.value.isLive) {
                    finishLiveSession(
                        summary = "ABC Finance loan promo call — politely declined automatically.",
                        tag = CallTag.PROMO,
                        recordingUrl = "",
                        durationSec = _liveState.value.elapsedSec.coerceAtLeast(14)
                    )
                }
            } else {
                appendTranscript("caller", "Ji main Rohan bol raha hoon Delhivery se, aapka Amazon parcel gate number 2 pe aaya hai.")
                _liveState.value = _liveState.value.copy(
                    tag = CallTag.DELIVERY,
                    callerLabel = "Rohan (Delhivery)",
                    detectedReason = "Amazon parcel delivery at Gate 2 — waiting for your quick reply",
                    waveformLevel = 0.65f
                )
                AiCallScreeningNotification.showLiveCallerCard(appContext, _liveState.value)
                delay(1_200)
                if (!_liveState.value.isLive) return@launch
                appendTranscript("ai", "Ji Rohan, aapka naam aur parcel details owner ko live screen par dikh rahi hain. Ek second rukiye...")
                // Keep live briefly so user can test Quick Reply or Takeover!
                delay(12_000)
                if (_liveState.value.isLive) {
                    finishLiveSession(
                        summary = "Delhivery rider Rohan called for Amazon parcel at Gate 2.",
                        tag = CallTag.DELIVERY,
                        recordingUrl = "",
                        durationSec = _liveState.value.elapsedSec.coerceAtLeast(22)
                    )
                }
            }
        }
    }

    private fun appendTranscript(speaker: String, text: String) {
        val cur = _liveState.value
        val next = cur.copy(
            transcript = cur.transcript + ScreeningTranscriptLine(speaker = speaker, text = text),
            waveformLevel = if (speaker == "ai") 0.78f else 0.56f
        )
        _liveState.value = next
        AiCallScreeningNotification.showLiveCallerCard(appContext, next)
    }

    private fun startElapsedTimer(maxDurationSec: Int) {
        timerJob?.cancel()
        timerJob = scope.launch(Dispatchers.IO) {
            while (isActive && _liveState.value.isLive) {
                delay(1_000L)
                val cur = _liveState.value
                if (!cur.isLive) break
                val nextSec = cur.elapsedSec + 1
                val wave = if (cur.waveformLevel > 0.2f) (cur.waveformLevel * 0.75f) else 0.14f
                _liveState.value = cur.copy(elapsedSec = nextSec, waveformLevel = wave)
                if (nextSec >= maxDurationSec) {
                    finishLiveSession(
                        summary = cur.detectedReason.ifBlank { "Max call duration (${maxDurationSec}s) reached." },
                        tag = cur.tag,
                        recordingUrl = "",
                        durationSec = nextSec
                    )
                    break
                }
            }
        }
    }

    private fun finishLiveSession(
        summary: String,
        tag: CallTag,
        recordingUrl: String,
        durationSec: Int,
        takenOver: Boolean = _liveState.value.takeoverRequested
    ) {
        demoJob?.cancel()
        timerJob?.cancel()
        val cur = _liveState.value
        if (!cur.isLive && cur.callId.isBlank()) return

        val record = ScreenedCallRecord(
            id = cur.callId.ifBlank { "scr_${System.currentTimeMillis()}" },
            callerNumber = cur.callerNumber,
            callerName = cur.callerLabel,
            startedAtMs = System.currentTimeMillis() - (durationSec * 1000L),
            endedAtMs = System.currentTimeMillis(),
            durationSec = durationSec,
            tag = tag,
            reasonSummary = summary,
            transcript = cur.transcript,
            recordingUrl = recordingUrl,
            promoMuted = cur.promoMuted,
            takenOver = takenOver,
            unread = true
        )
        store.upsertRecord(record)
        AiCallScreeningNotification.showSummaryCard(appContext, record)

        _liveState.value = cur.copy(
            isLive = false,
            connectionStatus = "completed",
            detectedReason = summary,
            tag = tag,
            waveformLevel = 0f
        )
    }
}
