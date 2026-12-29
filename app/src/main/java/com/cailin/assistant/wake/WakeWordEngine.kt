package com.cailin.assistant.wake

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.data.WakeListeningMode
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

data class WakeEngineStatus(
    val running: Boolean = false,
    val statusText: String = "idle",
    val activePhrasesCount: Int = 0,
    val lastMatchedPhrase: String = "",
    val lastDetectedAtMs: Long = 0L,
    val listeningMode: WakeListeningMode = WakeListeningMode.ALWAYS_ON
)

/**
 * Gemini-style instant offline wake word detector:
 * - Evaluates Vosk partialResult in ~32 ms chunks so "Hey Cailin ..." triggers immediately
 *   without waiting 2 seconds for trailing silence.
 * - Includes US-English phonetic neighbors present in vosk-model-small-en-us-0.15
 *   ("caitlin", "kay lin", "kalin", "colin", "kellen", "kaelin") for high first-try recall.
 * - Computes rolling RMS over the recent ring buffer instead of resetting per final window.
 * - Recovers cleanly from transient mic preemption.
 */
class WakeWordEngine(
    context: Context,
    private val wakePhrasesProvider: () -> List<String> = { CailinConstants.WAKE_PHRASES },
    private val sensitivityProvider: () -> Float = { 0.72f },
    private val listeningModeProvider: () -> WakeListeningMode = { WakeListeningMode.ALWAYS_ON },
    private val onWakeDetected: (phrase: String, capturedPcm: ByteArray) -> Unit
) {
    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    private val stateLock = Any()
    private val lastTriggerMs = AtomicLong(0L)

    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var recognizer: Recognizer? = null
    private var worker: Thread? = null

    private val _status = MutableStateFlow(WakeEngineStatus())
    val status: StateFlow<WakeEngineStatus> = _status.asStateFlow()

    private val ringLock = Any()
    private val ringBuffer = ByteArray(RING_BUFFER_BYTES)
    private var ringWritePos = 0
    private var ringFilled = 0

    private val phoneticWakeAliases: Set<String> = setOf(
        "hey caitlin", "hey kay lin", "hey kay lynn", "hey kaelin", "hey kalin",
        "hey kailin", "hey sailin", "hey caylin", "hey cailyn",
        "hey colin", "hey kellen", "hey cullen", "hey helen", "hey ellen",
        "hey cay lin", "hey kelly", "hey kaylin", "a caitlin", "a cailin", "a kay lin",
        "hi caitlin", "hi kay lin", "hi kay lynn", "hi kaelin", "hi kalin",
        "hi kailin", "hi cailin", "hi colin", "hi kellen", "high caitlin", "high kay lin",
        "hello caitlin", "hello cailin", "hello kay lin", "hello kay lynn", "hello kaelin",
        "hello kalin", "hello kailin", "hello colin", "hello kellen",
        "sun caitlin", "soon cailin", "soon caitlin", "sun kalin", "suno cailin", "suno caitlin",
        "ok caitlin", "okay caitlin", "ok kailin", "okay kailin", "ok kay lin", "okay kay lin",
        "ok kaelin", "okay kaelin", "ok kalin", "okay kalin",
        "ok cay lin", "caitlin", "kaelin", "kalin", "kailin", "kay lin"
    )

    private fun buildActivePhrases(overridePhrases: List<String>? = null): Pair<Set<String>, String> {
        val configured = (overridePhrases ?: wakePhrasesProvider())
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
        if (configured.isEmpty()) return emptySet<String>() to """["[unk]"]"""

        val hasCailin = configured.any { it.contains("cailin") }
        val phrases = buildSet {
            addAll(configured)
            if (hasCailin) addAll(phoneticWakeAliases)
        }
        val grammar = (phrases + "[unk]")
            .distinct()
            .joinToString(prefix = "[", postfix = "]", separator = ",") { "\"$it\"" }
        return phrases to grammar
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        synchronized(stateLock) {
            if (running.get()) return true

            val mode = listeningModeProvider()
            if (mode == WakeListeningMode.TAP_ONLY) {
                _status.value = _status.value.copy(
                    running = false,
                    statusText = "tap-only mode",
                    listeningMode = mode
                )
                return false
            }

            val configured = wakePhrasesProvider().filter { it.isNotBlank() }
            if (configured.isEmpty()) {
                _status.value = _status.value.copy(
                    running = false,
                    statusText = "no wake words enabled",
                    activePhrasesCount = 0
                )
                return false
            }

            val (activePhrases, activeGrammar) = buildActivePhrases(configured)
            val model = VoskModelLoader.load(appContext)
            if (model == null) {
                _status.value = _status.value.copy(running = false, statusText = "vosk model unavailable")
                DiagnosticLogger.log("Wake", "Failed to load Vosk model")
                return false
            }

            val rec = runCatching {
                Recognizer(model, CailinConstants.MIC_SAMPLE_RATE.toFloat(), activeGrammar)
            }.getOrElse {
                runCatching { Recognizer(model, CailinConstants.MIC_SAMPLE_RATE.toFloat()) }.getOrNull()
            } ?: return false

            val minBuf = AudioRecord.getMinBufferSize(
                CailinConstants.MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val record = openMicWithFallback(minBuf)
            if (record == null) {
                runCatching { rec.close() }
                _status.value = _status.value.copy(running = false, statusText = "mic unavailable")
                DiagnosticLogger.log("Wake", "AudioRecord failed to open")
                return false
            }

            enableNoiseSuppressor(record.audioSessionId)
            resetRingBuffer()
            recognizer = rec
            audioRecord = record
            running.set(true)
            _status.value = _status.value.copy(
                running = true,
                statusText = if (mode == WakeListeningMode.LOW_POWER) "listening (low-power)" else "listening",
                activePhrasesCount = configured.size,
                listeningMode = mode
            )
            DiagnosticLogger.log("Wake", "Started (${configured.size} phrases, mode=${mode.label})")

            worker = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val chunkBytes = if (mode == WakeListeningMode.LOW_POWER) 2560 else 1024
                val buffer = ByteArray(chunkBytes)
                var consecutiveErrors = 0
                var activeRecord: AudioRecord = record
                var lastPartialCandidate = ""
                var partialHits = 0

                while (running.get()) {
                    val read = activeRecord.read(buffer, 0, buffer.size)
                    if (read <= 0) {
                        if (read < 0 && running.get()) {
                            consecutiveErrors++
                            if (consecutiveErrors > 20) {
                                DiagnosticLogger.log("Wake", "Mic read aborted ($read)")
                                _status.value = _status.value.copy(running = false, statusText = "mic interrupted")
                                break
                            }
                            runCatching { Thread.sleep((250L * consecutiveErrors).coerceAtMost(1_500L)) }
                            val reopened = openMicWithFallback(minBuf)
                            if (reopened != null) {
                                val prev = activeRecord
                                runCatching { prev.stop() }
                                runCatching { prev.release() }
                                activeRecord = reopened
                                audioRecord = reopened
                                enableNoiseSuppressor(reopened.audioSessionId)
                                consecutiveErrors = 0
                            }
                        }
                        continue
                    }
                    consecutiveErrors = 0
                    appendRing(buffer, read)

                    val isFinal = runCatching { rec.acceptWaveForm(buffer, read) }.getOrDefault(false)
                    val heardText = if (isFinal) {
                        extractFinalText(runCatching { rec.result }.getOrDefault(""))
                    } else {
                        extractPartialText(runCatching { rec.partialResult }.getOrDefault(""))
                    }

                    val matchedRaw = findMatchedPhrase(heardText, activePhrases)
                    if (matchedRaw != null) {
                        val isSingleWord = !matchedRaw.contains(' ')
                        if (!isFinal && isSingleWord) {
                            if (matchedRaw == lastPartialCandidate) partialHits++ else {
                                lastPartialCandidate = matchedRaw
                                partialHits = 1
                            }
                            if (partialHits < 2) continue
                        }

                        val now = System.currentTimeMillis()
                        if (now - lastTriggerMs.get() < TRIGGER_DEBOUNCE_MS) continue

                        val recentSnapshot = snapshotRing()
                        val recentRms = computePeakFrameRms(recentSnapshot)
                        val minRms = sensitivityToMinRms(sensitivityProvider())
                        if (recentRms >= minRms) {
                            lastTriggerMs.set(now)
                            val normalized = normalizeAlias(matchedRaw)
                            _status.value = _status.value.copy(
                                lastMatchedPhrase = normalized,
                                lastDetectedAtMs = now,
                                statusText = "detected: $normalized"
                            )
                            DiagnosticLogger.log("Wake", "Instant match '$normalized' (final=$isFinal, rms=${recentRms.toInt()})")
                            onWakeDetected(normalized, recentSnapshot)
                            break
                        }
                    } else if (isFinal) {
                        lastPartialCandidate = ""
                        partialHits = 0
                    }

                    if (mode.yieldMs > 0L) {
                        runCatching { Thread.sleep(mode.yieldMs) }
                    }
                }
            }, "CailinWakeWord").also { it.start() }

            return true
        }
    }

    @SuppressLint("MissingPermission")
    fun startLiveTest(
        phrasesToTest: List<String>,
        onHeard: (String) -> Unit,
        onMatch: (String) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        stop()
        synchronized(stateLock) {
            val clean = phrasesToTest.map { it.trim().lowercase() }.filter { it.isNotBlank() }
            if (clean.isEmpty()) {
                onError("no phrases to test")
                return false
            }
            val (activePhrases, grammar) = buildActivePhrases(clean)
            val model = VoskModelLoader.load(appContext) ?: run {
                onError("vosk model missing")
                return false
            }
            val rec = runCatching {
                Recognizer(model, CailinConstants.MIC_SAMPLE_RATE.toFloat(), grammar)
            }.getOrNull() ?: run {
                onError("recognizer init failed")
                return false
            }
            val minBuf = AudioRecord.getMinBufferSize(
                CailinConstants.MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val record = openMicWithFallback(minBuf) ?: run {
                runCatching { rec.close() }
                onError("microphone unavailable")
                return false
            }

            enableNoiseSuppressor(record.audioSessionId)
            recognizer = rec
            audioRecord = record
            running.set(true)
            _status.value = _status.value.copy(running = true, statusText = "testing wake word")

            worker = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val buf = ByteArray(1024)
                while (running.get()) {
                    val read = record.read(buf, 0, buf.size)
                    if (read <= 0) {
                        if (read < 0) break
                        continue
                    }
                    val isFinal = runCatching { rec.acceptWaveForm(buf, read) }.getOrDefault(false)
                    val text = if (isFinal) {
                        extractFinalText(runCatching { rec.result }.getOrDefault(""))
                    } else {
                        extractPartialText(runCatching { rec.partialResult }.getOrDefault(""))
                    }
                    if (text.isNotBlank()) {
                        onHeard(text)
                        val match = findMatchedPhrase(text, activePhrases)
                        if (match != null) {
                            onMatch(normalizeAlias(match))
                        }
                    }
                }
            }, "CailinWakeTest").also { it.start() }
            return true
        }
    }

    private fun findMatchedPhrase(heardText: String, activePhrases: Set<String>): String? {
        if (heardText.isBlank()) return null
        if (heardText in activePhrases) return heardText
        return activePhrases.firstOrNull { candidate ->
            candidate.isNotBlank() &&
                (heardText.startsWith("$candidate ") ||
                    heardText.endsWith(" $candidate") ||
                    heardText.contains(" $candidate "))
        }
    }

    private fun normalizeAlias(phrase: String): String = when {
        phrase in phoneticWakeAliases -> when {
            phrase.startsWith("hi ") || phrase.startsWith("high ") -> "hi cailin"
            phrase.startsWith("hello ") -> "hello cailin"
            phrase.startsWith("ok ") || phrase.startsWith("okay ") -> "ok cailin"
            else -> "hey cailin"
        }
        else -> phrase
    }

    private fun sensitivityToMinRms(sensitivity: Float): Float {
        // 1.0 -> 15f, 0.72 -> 48f, 0.30 -> 180f (works cleanly even with low-gain VOICE_RECOGNITION)
        val clamped = sensitivity.coerceIn(0.30f, 1.0f)
        return (1.06f - clamped) * 240f
    }

    private fun computePeakFrameRms(bytes: ByteArray): Float {
        if (bytes.size < 640) return 0f
        var best = 0f
        val step = 640
        var start = maxOf(0, bytes.size - CailinConstants.MIC_SAMPLE_RATE * 2 * 3 / 2)
        while (start + step <= bytes.size) {
            var sumSq = 0.0
            var count = 0
            var i = start
            while (i + 1 < start + step) {
                val s = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort().toDouble()
                sumSq += s * s
                count++
                i += 2
            }
            val rms = if (count == 0) 0f else sqrt(sumSq / count).toFloat()
            if (rms > best) best = rms
            start += step / 2
        }
        return best
    }

    private fun enableNoiseSuppressor(sessionId: Int) {
        if (NoiseSuppressor.isAvailable()) {
            runCatching { noiseSuppressor?.release() }
            noiseSuppressor = runCatching {
                NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
    }

    private fun resetRingBuffer() {
        synchronized(ringLock) {
            ringWritePos = 0
            ringFilled = 0
        }
    }

    private fun appendRing(src: ByteArray, length: Int) {
        synchronized(ringLock) {
            var offset = 0
            var remaining = length
            while (remaining > 0) {
                val space = ringBuffer.size - ringWritePos
                val chunk = minOf(remaining, space)
                System.arraycopy(src, offset, ringBuffer, ringWritePos, chunk)
                ringWritePos = (ringWritePos + chunk) % ringBuffer.size
                ringFilled = minOf(ringBuffer.size, ringFilled + chunk)
                offset += chunk
                remaining -= chunk
            }
        }
    }

    private fun snapshotRing(): ByteArray {
        synchronized(ringLock) {
            if (ringFilled == 0) return ByteArray(0)
            val out = ByteArray(ringFilled)
            val start = (ringWritePos - ringFilled + ringBuffer.size) % ringBuffer.size
            val firstPart = minOf(ringFilled, ringBuffer.size - start)
            System.arraycopy(ringBuffer, start, out, 0, firstPart)
            if (firstPart < ringFilled) {
                System.arraycopy(ringBuffer, 0, out, firstPart, ringFilled - firstPart)
            }
            return out
        }
    }

    @SuppressLint("MissingPermission")
    private fun openMicWithFallback(bufferSize: Int): AudioRecord? {
        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            val candidate = runCatching {
                AudioRecord(
                    source,
                    CailinConstants.MIC_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            }.getOrNull() ?: continue

            if (candidate.state != AudioRecord.STATE_INITIALIZED) {
                candidate.release()
                continue
            }

            runCatching { candidate.startRecording() }
            if (candidate.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                return candidate
            }
            runCatching { candidate.stop() }
            candidate.release()
        }
        return null
    }

    private fun extractFinalText(json: String): String {
        if (json.isBlank()) return ""
        return runCatching {
            JsonParser.parseString(json).asJsonObject
                .get("text")?.asString
                ?.trim()
                ?.lowercase()
                .orEmpty()
        }.getOrDefault("")
    }

    private fun extractPartialText(json: String): String {
        if (json.isBlank()) return ""
        return runCatching {
            JsonParser.parseString(json).asJsonObject
                .get("partial")?.asString
                ?.trim()
                ?.lowercase()
                .orEmpty()
        }.getOrDefault("")
    }

    fun stop() {
        val threadToJoin: Thread?
        val recToClose: Recognizer?
        val recordToRelease: AudioRecord?
        val nsToRelease: NoiseSuppressor?

        synchronized(stateLock) {
            running.set(false)
            threadToJoin = worker
            worker = null
            recToClose = recognizer
            recognizer = null
            recordToRelease = audioRecord
            audioRecord = null
            nsToRelease = noiseSuppressor
            noiseSuppressor = null
            runCatching { recordToRelease?.stop() }
        }

        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            runCatching { threadToJoin.join(700) }
        }
        runCatching { nsToRelease?.release() }
        runCatching { recordToRelease?.release() }
        runCatching { recToClose?.close() }
        _status.value = _status.value.copy(running = false, statusText = "standby")
    }

    fun isRunning(): Boolean = running.get()

    private companion object {
        const val RING_BUFFER_BYTES = CailinConstants.MIC_SAMPLE_RATE * 2 * 5 / 2
        const val TRIGGER_DEBOUNCE_MS = 1_200L
    }
}
