package com.cailin.assistant.wake

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import com.google.gson.JsonParser
import com.cailin.assistant.data.CailinConstants
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline wake word detector constrained strictly to WAKE_PHRASES (and verified
 * phonetic equivalents in vosk-model-small-en-us-0.15) + [unk].
 * Ignores partialResult completely and fires only on finalized matches.
 * Keeps a rolling 2.5s PCM ring buffer so voice matching can verify the speaker.
 * Synchronous stop() releases AudioRecord and closes Recognizer before returning.
 */
class WakeWordEngine(
    context: Context,
    private val wakePhrasesProvider: () -> List<String> = { CailinConstants.WAKE_PHRASES },
    private val onWakeDetected: (phrase: String, capturedPcm: ByteArray) -> Unit
) {
    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    private val stateLock = Any()

    private var audioRecord: AudioRecord? = null
    private var recognizer: Recognizer? = null
    private var worker: Thread? = null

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
        "hey kay lynn",
        "ok kay lynn",
        "hey cay lin",
        "ok cay lin"
    )

    private fun buildActivePhrases(): Pair<Set<String>, String> {
        val configured = wakePhrasesProvider()
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .ifEmpty { CailinConstants.WAKE_PHRASES }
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

            val (activePhrases, activeGrammar) = buildActivePhrases()
            val model = VoskModelLoader.load(appContext) ?: return false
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
                return false
            }

            resetRingBuffer()
            recognizer = rec
            audioRecord = record
            running.set(true)

            worker = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val buffer = ByteArray(2048)
                while (running.get()) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read <= 0) {
                        if (read < 0) break
                        continue
                    }
                    appendRing(buffer, read)
                    // Only finalized results are checked; partialResult is ignored completely.
                    val isFinal = runCatching { rec.acceptWaveForm(buffer, read) }.getOrDefault(false)
                    if (isFinal) {
                        val text = extractFinalText(runCatching { rec.result }.getOrDefault(""))
                        if (text in activePhrases) {
                            val matchedPhrase = if (text in phoneticWakeAliases) "hey cailin" else text
                            val snapshot = snapshotRing()
                            onWakeDetected(matchedPhrase, snapshot)
                            break
                        }
                    }
                }
            }, "CailinWakeWord").also { it.start() }

            return true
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
    }

    fun isRunning(): Boolean = running.get()

    private companion object {
        // 2.5 seconds of 16 kHz mono 16-bit PCM
        const val RING_BUFFER_BYTES = CailinConstants.MIC_SAMPLE_RATE * 2 * 5 / 2
    }
}
