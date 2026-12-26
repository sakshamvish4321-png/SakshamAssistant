package com.cailin.assistant.wake

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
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
 * Always-ready offline wake word detector supporting multiple simultaneous wake words,
 * adjustable sensitivity energy gating, low-power listening mode, live testing,
 * and a rolling 2.5s PCM ring buffer for speaker verification.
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

    private var audioRecord: AudioRecord? = null
    private var recognizer: Recognizer? = null
    private var worker: Thread? = null

    private val _status = MutableStateFlow(WakeEngineStatus())
    val status: StateFlow<WakeEngineStatus> = _status.asStateFlow()

    private val ringLock = Any()
    private val ringBuffer = ByteArray(RING_BUFFER_BYTES)
    private var ringWritePos = 0
    private var ringFilled = 0

    private val phoneticWakeAliases: Set<String> = setOf(
        "hey kaelin",
        "ok kaelin",
        "okay kaelin",
        "kaelin",
        "hey kalin",
        "ok kalin",
        "okay kalin",
        "kalin",
        "hey kay lin",
        "ok kay lin",
        "hi kay lin",
        "hello kay lin",
        "hey kay lynn",
        "ok kay lynn",
        "hey cay lin",
        "ok cay lin"
    )

    private fun buildActivePhrases(overridePhrases: List<String>? = null): Pair<Set<String>, String> {
        val configured = (overridePhrases ?: wakePhrasesProvider())
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
        if (configured.isEmpty()) return emptySet<String>() to """["[unk]"]"""

        val hasDefaultCailin = configured.any { it.contains("cailin") }
        val phrases = buildSet {
            addAll(configured)
            if (hasDefaultCailin) addAll(phoneticWakeAliases)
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
            }.getOrNull() ?: return false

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
                val chunkBytes = if (mode == WakeListeningMode.LOW_POWER) 3200 else 2048
                val buffer = ByteArray(chunkBytes)
                var peakWindowRms = 0f

                while (running.get()) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read <= 0) {
                        if (read < 0) break
                        continue
                    }
                    appendRing(buffer, read)
                    val rms = computeRms(buffer, read)
                    if (rms > peakWindowRms) peakWindowRms = rms

                    val isFinal = runCatching { rec.acceptWaveForm(buffer, read) }.getOrDefault(false)
                    if (isFinal) {
                        val text = extractFinalText(runCatching { rec.result }.getOrDefault(""))
                        val minRms = sensitivityToMinRms(sensitivityProvider())
                        if (text in activePhrases && peakWindowRms >= minRms) {
                            val matchedPhrase = if (text in phoneticWakeAliases) {
                                normalizeAlias(text)
                            } else {
                                text
                            }
                            val snapshot = snapshotRing()
                            _status.value = _status.value.copy(
                                lastMatchedPhrase = matchedPhrase,
                                lastDetectedAtMs = System.currentTimeMillis(),
                                statusText = "detected: $matchedPhrase"
                            )
                            DiagnosticLogger.log("Wake", "Matched '$matchedPhrase' (rms=${peakWindowRms.toInt()})")
                            onWakeDetected(matchedPhrase, snapshot)
                            break
                        }
                        peakWindowRms = 0f
                    }

                    if (mode.yieldMs > 0L) {
                        runCatching { Thread.sleep(mode.yieldMs) }
                    }
                }
            }, "CailinWakeWord").also { it.start() }

            return true
        }
    }

    /**
     * Runs a real live mic test session against specific wake phrases for the Wake Word settings screen.
     * Caller must call stop() before starting and call returned handle's stop() when done.
     */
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

            recognizer = rec
            audioRecord = record
            running.set(true)
            _status.value = _status.value.copy(running = true, statusText = "testing wake word")

            worker = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val buf = ByteArray(2048)
                while (running.get()) {
                    val read = record.read(buf, 0, buf.size)
                    if (read <= 0) {
                        if (read < 0) break
                        continue
                    }
                    val isFinal = runCatching { rec.acceptWaveForm(buf, read) }.getOrDefault(false)
                    if (isFinal) {
                        val text = extractFinalText(runCatching { rec.result }.getOrDefault(""))
                        if (text.isNotBlank()) {
                            onHeard(text)
                            if (text in activePhrases) {
                                val matched = if (text in phoneticWakeAliases) normalizeAlias(text) else text
                                onMatch(matched)
                            }
                        }
                    } else {
                        val partial = extractPartialText(runCatching { rec.partialResult }.getOrDefault(""))
                        if (partial.isNotBlank()) onHeard(partial)
                    }
                }
            }, "CailinWakeTest").also { it.start() }
            return true
        }
    }

    private fun normalizeAlias(alias: String): String = when {
        alias.startsWith("hi ") -> "hi cailin"
        alias.startsWith("hello ") -> "hello cailin"
        else -> "hey cailin"
    }

    private fun sensitivityToMinRms(sensitivity: Float): Float {
        // 1.0 (most sensitive) -> ~45 RMS, 0.3 (strict) -> ~650 RMS
        val clamped = sensitivity.coerceIn(0.30f, 1.0f)
        return (1.05f - clamped) * 850f
    }

    private fun computeRms(bytes: ByteArray, length: Int): Float {
        if (length < 2) return 0f
        var sumSq = 0.0
        var count = 0
        var i = 0
        while (i + 1 < length) {
            val s = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort().toDouble()
            sumSq += s * s
            count++
            i += 2
        }
        return if (count == 0) 0f else sqrt(sumSq / count).toFloat()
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

        synchronized(stateLock) {
            running.set(false)
            threadToJoin = worker
            worker = null
            recToClose = recognizer
            recognizer = null
            recordToRelease = audioRecord
            audioRecord = null
            runCatching { recordToRelease?.stop() }
        }

        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            runCatching { threadToJoin.join(700) }
        }
        runCatching { recordToRelease?.release() }
        runCatching { recToClose?.close() }
        _status.value = _status.value.copy(running = false, statusText = "standby")
    }

    fun isRunning(): Boolean = running.get()

    private companion object {
        const val RING_BUFFER_BYTES = CailinConstants.MIC_SAMPLE_RATE * 2 * 5 / 2
    }
}
