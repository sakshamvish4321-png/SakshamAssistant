package com.cailin.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin

/**
 * Plays a subtle synthetic two-tone chime while a live session connects.
 */
object ChimePlayer {

    private const val SAMPLE_RATE = 24_000

    @Volatile
    var suppressedForCall: Boolean = false

    fun playConnectChime() {
        if (suppressedForCall) return
        Thread({
            val samples = buildTwoToneSamples()
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(samples.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
            }.getOrNull() ?: return@Thread

            runCatching {
                track.write(samples, 0, samples.size)
                track.play()
                Thread.sleep(130)
                track.stop()
            }
            runCatching { track.release() }
        }, "CailinChime").start()
    }

    private fun buildTwoToneSamples(): ShortArray {
        val tone1Samples = (SAMPLE_RATE * 0.042).toInt()
        val gapSamples = (SAMPLE_RATE * 0.012).toInt()
        val tone2Samples = (SAMPLE_RATE * 0.056).toInt()
        val out = ShortArray(tone1Samples + gapSamples + tone2Samples)

        writeTone(out, 0, tone1Samples, 520.0, 0.14)
        writeTone(out, tone1Samples + gapSamples, tone2Samples, 740.0, 0.16)
        return out
    }

    private fun writeTone(
        buffer: ShortArray,
        offset: Int,
        count: Int,
        freqHz: Double,
        volume: Double
    ) {
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / count.coerceAtLeast(1)
            val env = when {
                progress < 0.12 -> progress / 0.12
                progress > 0.72 -> (1.0 - progress) / 0.28
                else -> 1.0
            }.coerceIn(0.0, 1.0)
            val sample = sin(2.0 * PI * freqHz * t) * volume * env
            buffer[offset + i] = (sample * Short.MAX_VALUE).toInt().toShort()
        }
    }
}
