package com.cailin.assistant.voice

import kotlin.math.sqrt

enum class DetectedEmotion(val label: String, val ttsPitch: Float, val ttsRate: Float) {
    CALM("calm", 1.02f, 0.96f),
    EXCITED("excited", 1.08f, 1.06f),
    STRESSED("stressed", 0.98f, 0.92f),
    SAD("empathetic", 0.97f, 0.90f),
    NEUTRAL("neutral", 1.04f, 1.00f)
}

/**
 * Lightweight on-device acoustic + lexical emotion analyzer for emotion-aware
 * replies and adaptive offline TTS cadence.
 */
object EmotionAnalyzer {

    fun analyze(text: String, pcmBytes: ByteArray = ByteArray(0)): DetectedEmotion {
        val lower = text.lowercase()
        val rms = computeRms(pcmBytes)

        val stressedWords = listOf(
            "urgent", "help", "stressed", "panic", "broken", "error", "crash", "stuck", "hurry", "angry"
        )
        val sadWords = listOf(
            "sad", "tired", "upset", "lonely", "depressed", "worried", "sorry", "failed"
        )
        val excitedWords = listOf(
            "awesome", "amazing", "great", "happy", "love", "excited", "yay", "wow", "perfect"
        )

        return when {
            stressedWords.any { lower.contains(it) } || rms > 5500f -> DetectedEmotion.STRESSED
            sadWords.any { lower.contains(it) } -> DetectedEmotion.SAD
            excitedWords.any { lower.contains(it) } || text.contains("!") -> DetectedEmotion.EXCITED
            rms in 100f..1200f && text.length < 40 -> DetectedEmotion.CALM
            else -> DetectedEmotion.NEUTRAL
        }
    }

    private fun computeRms(bytes: ByteArray): Float {
        if (bytes.size < 2) return 0f
        var sumSq = 0.0
        var count = 0
        var i = 0
        while (i + 1 < bytes.size) {
            val s = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort().toDouble()
            sumSq += s * s
            count++
            i += 2
        }
        return if (count == 0) 0f else sqrt(sumSq / count).toFloat()
    }
}
