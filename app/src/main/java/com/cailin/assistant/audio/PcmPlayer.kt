package com.cailin.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import com.cailin.assistant.data.CailinConstants
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.sqrt

private class AudioChunk(val generation: Int, val pcm: ByteArray)

/**
 * Low-latency 24 kHz mono 16-bit PCM player with atomic generation counter
 * for immediate interruption flushing.
 */
class PcmPlayer(
    private val onAudioLevel: (Float) -> Unit,
    private val onSpeakingChanged: (Boolean) -> Unit,
    private val usage: Int = AudioAttributes.USAGE_VOICE_COMMUNICATION
) {
    private val queue = LinkedBlockingQueue<AudioChunk>()
    private val generation = AtomicInteger(0)
    private val running = AtomicBoolean(false)
    private val lastPlaybackMs = AtomicLong(0L)
    private val speaking = AtomicBoolean(false)
    private var lastReportedLevel = -1f

    private var track: AudioTrack? = null
    private var worker: Thread? = null

    fun start() {
        if (running.getAndSet(true)) return

        val minBuf = AudioTrack.getMinBufferSize(
            CailinConstants.PLAYBACK_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        val attrs = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(CailinConstants.PLAYBACK_SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val audioTrack = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        track = audioTrack
        runCatching { audioTrack.play() }

        worker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            while (running.get()) {
                val chunk = queue.poll(25, TimeUnit.MILLISECONDS)
                if (chunk == null) {
                    if (speaking.get() && System.currentTimeMillis() - lastPlaybackMs.get() > 150L) {
                        speaking.set(false)
                        onAudioLevel(0f)
                        onSpeakingChanged(false)
                    }
                    continue
                }
                if (chunk.generation != generation.get()) continue

                if (!speaking.getAndSet(true)) {
                    onSpeakingChanged(true)
                }
                lastPlaybackMs.set(System.currentTimeMillis())
                val level = computeLevel(chunk.pcm)
                if (abs(level - lastReportedLevel) >= 0.015f || (level == 0f && lastReportedLevel != 0f)) {
                    lastReportedLevel = level
                    onAudioLevel(level)
                }

                val activeTrack = track ?: continue
                if (chunk.generation == generation.get()) {
                    runCatching {
                        activeTrack.write(chunk.pcm, 0, chunk.pcm.size, AudioTrack.WRITE_BLOCKING)
                    }
                }
                lastPlaybackMs.set(System.currentTimeMillis())
            }
        }, "CailinPcmPlayer").also { it.start() }
    }

    fun enqueue(pcm: ByteArray) {
        if (!running.get() || pcm.isEmpty()) return
        queue.offer(AudioChunk(generation.get(), pcm))
    }

    fun interrupt() {
        generation.incrementAndGet()
        queue.clear()
        val activeTrack = track
        if (activeTrack != null) {
            runCatching {
                activeTrack.pause()
                activeTrack.flush()
                activeTrack.play()
            }
        }
        if (speaking.getAndSet(false)) {
            onAudioLevel(0f)
            onSpeakingChanged(false)
        }
    }

    fun isSpeaking(): Boolean = speaking.get() || queue.isNotEmpty()

    private fun computeLevel(bytes: ByteArray): Float {
        val samples = bytes.size / 2
        if (samples <= 0) return 0f
        var sum = 0.0
        var i = 0
        while (i + 1 < bytes.size) {
            val sample = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort()
            val norm = sample / 32768.0
            sum += norm * norm
            i += 2
        }
        return (sqrt(sum / samples) * 3.2).toFloat().coerceIn(0f, 1f)
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        generation.incrementAndGet()
        queue.clear()
        val t = worker
        worker = null
        val activeTrack = track
        track = null
        runCatching { activeTrack?.pause() }
        runCatching { activeTrack?.flush() }
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(500) }
        }
        runCatching { activeTrack?.stop() }
        runCatching { activeTrack?.release() }
        if (speaking.getAndSet(false)) {
            onAudioLevel(0f)
            onSpeakingChanged(false)
        }
    }
}
