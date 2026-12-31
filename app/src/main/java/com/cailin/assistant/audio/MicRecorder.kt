package com.cailin.assistant.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import com.cailin.assistant.data.CailinConstants
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Streams 16 kHz mono 16-bit PCM in 20 ms chunks (640 bytes) on an urgent-audio thread.
 * Opens with VOICE_COMMUNICATION and automatically falls back to MIC if needed.
 */
class MicRecorder(
    private val onChunk: (pcmBytes: ByteArray) -> Unit,
    private val onAudioLevel: (Float) -> Unit,
    private val onError: (String) -> Unit
) {
    private val running = AtomicBoolean(false)
    private val released = AtomicBoolean(false)
    private var worker: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private var lastReportedLevel = -1f

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running.get()) return true

        val minBuf = AudioRecord.getMinBufferSize(
            CailinConstants.MIC_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(CailinConstants.MIC_CHUNK_BYTES * 4)

        val record = openWithFallback(minBuf)
        if (record == null) {
            onError("mic unavailable")
            return false
        }

        released.set(false)
        audioRecord = record
        enableEffects(record.audioSessionId)
        running.set(true)

        val startMs = System.currentTimeMillis()
        worker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ByteArray(CailinConstants.MIC_CHUNK_BYTES)
            try {
                while (running.get()) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read <= 0) {
                        if (read < 0 && running.get()) {
                            onError("mic read error $read")
                            break
                        }
                        continue
                    }
                    val chunk = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                    val level = computeRmsLevel(chunk, read)
                    if (level == 0f && lastReportedLevel != 0f || abs(level - lastReportedLevel) >= 0.015f) {
                        lastReportedLevel = level
                        onAudioLevel(level)
                    }

                    // Mute sending briefly at session start so the chime does not echo.
                    if (System.currentTimeMillis() - startMs >= CailinConstants.MIC_MUTE_STARTUP_MS) {
                        onChunk(chunk)
                    }
                }
            } finally {
                if (!running.get()) {
                    releaseAudioOnce(record)
                }
            }
        }, "CailinMicRecorder").also { it.start() }

        return true
    }

    @SuppressLint("MissingPermission")
    private fun openWithFallback(bufferSize: Int): AudioRecord? {
        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC
        )
        repeat(3) { attempt ->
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
            if (attempt < 2) runCatching { Thread.sleep(60L) }
        }
        return null
    }

    private fun enableEffects(sessionId: Int) {
        if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching {
                AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
        if (NoiseSuppressor.isAvailable()) {
            ns = runCatching {
                NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
        if (AutomaticGainControl.isAvailable()) {
            agc = runCatching {
                AutomaticGainControl.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
    }

    private fun computeRmsLevel(bytes: ByteArray, length: Int): Float {
        val samples = length / 2
        if (samples <= 0) return 0f
        var sum = 0.0
        var i = 0
        while (i + 1 < length) {
            val sample = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort()
            val norm = sample / 32768.0
            sum += norm * norm
            i += 2
        }
        return (sqrt(sum / samples) * 3.8).toFloat().coerceIn(0f, 1f)
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        val record = audioRecord
        audioRecord = null
        runCatching { record?.stop() }
        val t = worker
        worker = null
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(800) }
        }
        releaseAudioOnce(record)
        onAudioLevel(0f)
    }

    private fun releaseAudioOnce(record: AudioRecord?) {
        if (!released.compareAndSet(false, true)) return
        runCatching { aec?.release() }
        runCatching { ns?.release() }
        runCatching { agc?.release() }
        aec = null
        ns = null
        agc = null
        runCatching { record?.stop() }
        runCatching { record?.release() }
    }
}
