package com.saksham.cailin.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import com.saksham.cailin.data.SakshamConstants
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Lightweight mic VAD monitor active only during TTS playback to detect
 * natural user barge-in interruptions while hardware AEC cancels speaker echo.
 */
class VoiceBargeInMonitor(
    private val onBargeInDetected: () -> Unit
) {
    private val running = AtomicBoolean(false)
    private val lock = Any()
    private var worker: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        synchronized(lock) {
            if (running.get()) return true

            val minBuf = AudioRecord.getMinBufferSize(
                SakshamConstants.MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(SakshamConstants.MIC_CHUNK_BYTES * 4)

            val record = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SakshamConstants.MIC_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
            }.getOrNull() ?: return false

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                return false
            }

            runCatching { record.startRecording() }
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                runCatching { record.stop() }
                record.release()
                return false
            }

            if (AcousticEchoCanceler.isAvailable()) {
                aec = runCatching { AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = runCatching { NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
            }

            audioRecord = record
            running.set(true)

            worker = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val buf = ByteArray(SakshamConstants.MIC_CHUNK_BYTES)
                var hotFrames = 0
                val startMs = System.currentTimeMillis()
                while (running.get()) {
                    val read = record.read(buf, 0, buf.size)
                    if (read <= 0) {
                        if (read < 0) break
                        continue
                    }
                    // Ignore initial 350ms so speaker startup transient does not self-trigger.
                    if (System.currentTimeMillis() - startMs < 350L) continue

                    val rms = computeRms(buf, read)
                    if (rms > BARGE_IN_RMS_THRESHOLD) {
                        hotFrames++
                        if (hotFrames >= REQUIRED_HOT_FRAMES) {
                            onBargeInDetected()
                            break
                        }
                    } else {
                        hotFrames = (hotFrames - 1).coerceAtLeast(0)
                    }
                }
            }, "CailinBargeInVad").also { it.start() }
            return true
        }
    }

    fun stop() {
        val threadToJoin: Thread?
        val rec: AudioRecord?
        val aecRef: AcousticEchoCanceler?
        val nsRef: NoiseSuppressor?

        synchronized(lock) {
            if (!running.getAndSet(false) && audioRecord == null) return
            threadToJoin = worker
            worker = null
            rec = audioRecord
            audioRecord = null
            aecRef = aec
            aec = null
            nsRef = ns
            ns = null
            runCatching { rec?.stop() }
        }

        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            runCatching { threadToJoin.join(500) }
        }
        runCatching { aecRef?.release() }
        runCatching { nsRef?.release() }
        runCatching { rec?.release() }
    }

    private fun computeRms(bytes: ByteArray, length: Int): Float {
        val samples = length / 2
        if (samples <= 0) return 0f
        var sum = 0.0
        var i = 0
        while (i + 1 < length) {
            val s = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort()
            val n = s / 32768.0
            sum += n * n
            i += 2
        }
        return sqrt(sum / samples).toFloat()
    }

    private companion object {
        const val BARGE_IN_RMS_THRESHOLD = 0.085f
        const val REQUIRED_HOT_FRAMES = 6 // ~120ms sustained speech
    }
}
