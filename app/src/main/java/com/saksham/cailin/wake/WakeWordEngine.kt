package com.saksham.cailin.wake

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import com.google.gson.JsonParser
import com.saksham.cailin.data.SakshamConstants
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline wake word detector constrained strictly to WAKE_PHRASES + [unk].
 * Ignores partialResult completely and fires only on finalized exact matches.
 * Synchronous stop() releases AudioRecord and closes Recognizer before returning.
 */
class WakeWordEngine(
    context: Context,
    private val onWakeDetected: (phrase: String) -> Unit
) {
    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    private val stateLock = Any()

    private var audioRecord: AudioRecord? = null
    private var recognizer: Recognizer? = null
    private var worker: Thread? = null

    // vosk-model-small-en-us-0.15 lacks the spelling "cailin", so constrain Vosk
    // strictly to verified homophones ("kaelin", "kalin", "kay lin/lynn") + [unk].
    private val wakeGrammarPhrases: Set<String> = setOf(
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

    private val grammarJson: String =
        (wakeGrammarPhrases.toList() + "[unk]").joinToString(
            prefix = "[",
            postfix = "]",
            separator = ","
        ) { "\"$it\"" }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        synchronized(stateLock) {
            if (running.get()) return true

            val model = VoskModelLoader.load(appContext) ?: return false
            val rec = runCatching {
                Recognizer(model, SakshamConstants.MIC_SAMPLE_RATE.toFloat(), grammarJson)
            }.getOrNull() ?: return false

            val minBuf = AudioRecord.getMinBufferSize(
                SakshamConstants.MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val record = openMicWithFallback(minBuf)
            if (record == null) {
                runCatching { rec.close() }
                return false
            }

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
                    // Only finalized results are checked; partialResult is ignored completely.
                    val isFinal = runCatching { rec.acceptWaveForm(buffer, read) }.getOrDefault(false)
                    if (isFinal) {
                        val text = extractFinalText(runCatching { rec.result }.getOrDefault(""))
                        if (text in SakshamConstants.WAKE_PHRASES || text in wakeGrammarPhrases) {
                            onWakeDetected("hey cailin")
                            break
                        }
                    }
                }
            }, "SakshamWakeWord").also { it.start() }

            return true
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
                    SakshamConstants.MIC_SAMPLE_RATE,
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
}
