package com.cailin.assistant.wake

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.VoicePrintStore
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class VoiceMatchResult(
    val matched: Boolean,
    val score: Float,
    val hasVoicePrint: Boolean,
    val speechDetected: Boolean
)

/**
 * Pure-Kotlin offline speaker verification using MFCC (c1..c13 mean + std)
 * over voiced 16 kHz PCM frames, click-resilient gain normalization, and
 * multi-template + centroid cosine similarity against VoicePrintStore.
 */
class VoiceMatcher(private val store: VoicePrintStore) {

    fun enroll(samplesPcm: List<ByteArray>): Boolean {
        val embeddings = samplesPcm.mapNotNull { extractEmbedding(it) }
        if (embeddings.size < 2) return false
        val dim = embeddings.first().size
        val avg = FloatArray(dim)
        for (emb in embeddings) {
            if (emb.size != dim) continue
            for (i in 0 until dim) avg[i] += emb[i]
        }
        val normalized = l2Normalize(avg) ?: return false
        store.saveTemplates(embeddings, normalized, enableUnlock = true)
        return true
    }

    fun isValidSample(pcmBytes: ByteArray): Boolean = extractEmbedding(pcmBytes) != null

    fun verify(pcmBytes: ByteArray): VoiceMatchResult {
        val enrolled = store.getEmbedding()
            ?: return VoiceMatchResult(
                matched = false,
                score = 0f,
                hasVoicePrint = false,
                speechDetected = false
            )
        // Focus on the trailing 1.4s of a wake ring-buffer snapshot first so earlier room noise doesn't dilute the wake phrase.
        val probe = if (pcmBytes.size > FOCUSED_WAKE_BYTES) {
            val tail = pcmBytes.copyOfRange(pcmBytes.size - FOCUSED_WAKE_BYTES, pcmBytes.size)
            extractEmbedding(tail) ?: extractEmbedding(pcmBytes)
        } else {
            extractEmbedding(pcmBytes)
        } ?: return VoiceMatchResult(
            matched = false,
            score = 0f,
            hasVoicePrint = true,
            speechDetected = false
        )
        val centroidSim = cosineSimilarity(enrolled, probe)
        val templates = store.getTemplates()
        val similarity = if (templates.isNotEmpty()) {
            val bestTemplate = templates.maxOf { cosineSimilarity(it, probe) }
            (centroidSim * 0.60f + bestTemplate * 0.40f).coerceIn(-1f, 1f)
        } else {
            centroidSim
        }
        val matched = similarity >= store.getThreshold()
        return VoiceMatchResult(
            matched = matched,
            score = similarity,
            hasVoicePrint = true,
            speechDetected = true
        )
    }

    fun extractEmbedding(pcmBytes: ByteArray): FloatArray? {
        if (pcmBytes.size < FRAME_SIZE * 2 * MIN_VOICED_FRAMES) return null
        val sampleCount = pcmBytes.size / 2
        val raw = FloatArray(sampleCount)
        var meanDc = 0.0
        val samplePeaks = FloatArray((sampleCount + 159) / 160)
        var peakIdx = 0
        var blockMax = 0f
        for (i in 0 until sampleCount) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            val v = ((hi shl 8) or lo).toShort() / 32768f
            raw[i] = v
            meanDc += v
            val a = abs(v)
            if (a > blockMax) blockMax = a
            if ((i + 1) % 160 == 0 || i == sampleCount - 1) {
                if (peakIdx < samplePeaks.size) {
                    samplePeaks[peakIdx++] = blockMax
                }
                blockMax = 0f
            }
        }
        val sortedPeaks = samplePeaks.copyOf(peakIdx).apply { sort() }
        if (sortedPeaks.isEmpty()) return null
        // Use 95th-percentile block peak so single AudioRecord click transients don't crush gain.
        val refPeak = sortedPeaks[(sortedPeaks.size * 0.95f).toInt().coerceIn(0, sortedPeaks.lastIndex)]
        if (refPeak < 0.003f) return null
        val dc = (meanDc / sampleCount).toFloat()
        val normGain = (0.75f / refPeak).coerceIn(1f, 32f)
        for (i in 0 until sampleCount) {
            raw[i] = ((raw[i] - dc) * normGain).coerceIn(-1f, 1f)
        }

        // Pre-emphasis filter
        val signal = FloatArray(sampleCount)
        signal[0] = raw[0]
        for (i in 1 until sampleCount) {
            signal[i] = raw[i] - 0.97f * raw[i - 1]
        }

        // Frame energy for adaptive VAD
        val frameEnergies = mutableListOf<Float>()
        val frameStarts = mutableListOf<Int>()
        var pos = 0
        while (pos + FRAME_SIZE <= sampleCount) {
            var sumSq = 0.0
            for (j in 0 until FRAME_SIZE) {
                val v = raw[pos + j]
                sumSq += v * v
            }
            val rms = sqrt(sumSq / FRAME_SIZE).toFloat()
            frameEnergies.add(rms)
            frameStarts.add(pos)
            pos += FRAME_HOP
        }
        if (frameEnergies.size < MIN_VOICED_FRAMES) return null

        val sorted = frameEnergies.sorted()
        val noiseFloor = sorted[(sorted.size * 0.2f).toInt().coerceIn(0, sorted.lastIndex)]
        val peakEnergy = sorted[(sorted.size * 0.95f).toInt().coerceIn(0, sorted.lastIndex)]
        if (peakEnergy < 0.008f) return null
        val energyThreshold = max(0.005f, max(noiseFloor * 1.65f, peakEnergy * 0.09f))

        val voicedMfccs = mutableListOf<FloatArray>()
        val fftRe = FloatArray(FFT_SIZE)
        val fftIm = FloatArray(FFT_SIZE)
        val power = FloatArray(FFT_SIZE / 2 + 1)
        val melEnergies = FloatArray(NUM_MEL_FILTERS)

        for (idx in frameStarts.indices) {
            if (frameEnergies[idx] < energyThreshold) continue
            val start = frameStarts[idx]
            fftRe.fill(0f)
            fftIm.fill(0f)
            for (j in 0 until FRAME_SIZE) {
                fftRe[j] = signal[start + j] * HAMMING_WINDOW[j]
            }
            fft(fftRe, fftIm)
            for (k in 0..FFT_SIZE / 2) {
                power[k] = fftRe[k] * fftRe[k] + fftIm[k] * fftIm[k]
            }
            for (m in 0 until NUM_MEL_FILTERS) {
                var e = 0f
                val filter = MEL_FILTERBANK[m]
                for (k in filter.indices) {
                    e += power[k] * filter[k]
                }
                melEnergies[m] = ln(max(e, 1e-9f))
            }
            val mfcc = FloatArray(NUM_MFCC)
            for (c in 1..NUM_MFCC) {
                var sum = 0f
                for (m in 0 until NUM_MEL_FILTERS) {
                    sum += melEnergies[m] * DCT_MATRIX[c - 1][m]
                }
                mfcc[c - 1] = sum
            }
            voicedMfccs.add(mfcc)
        }

        if (voicedMfccs.size < MIN_VOICED_FRAMES) return null

        // Cepstral mean & std across voiced frames -> 26-dim speaker vector
        val n = voicedMfccs.size.toFloat()
        val mean = FloatArray(NUM_MFCC)
        for (vec in voicedMfccs) {
            for (c in 0 until NUM_MFCC) mean[c] += vec[c]
        }
        for (c in 0 until NUM_MFCC) mean[c] /= n

        val std = FloatArray(NUM_MFCC)
        for (vec in voicedMfccs) {
            for (c in 0 until NUM_MFCC) {
                val d = vec[c] - mean[c]
                std[c] += d * d
            }
        }
        for (c in 0 until NUM_MFCC) {
            std[c] = sqrt(std[c] / n)
        }

        val combined = FloatArray(NUM_MFCC * 2)
        for (c in 0 until NUM_MFCC) {
            combined[c] = mean[c]
            combined[NUM_MFCC + c] = std[c] * 0.7f
        }
        return l2Normalize(combined)
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na) * sqrt(nb)
        if (denom <= 1e-9f) return 0f
        return (dot / denom).coerceIn(-1f, 1f)
    }

    private fun l2Normalize(vec: FloatArray): FloatArray? {
        var normSq = 0f
        for (v in vec) normSq += v * v
        val norm = sqrt(normSq)
        if (norm <= 1e-6f || norm.isNaN()) return null
        return FloatArray(vec.size) { vec[it] / norm }
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wLenRe = cos(ang).toFloat()
            val wLenIm = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until len / 2) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + len / 2] * wRe - im[i + k + len / 2] * wIm
                    val vIm = re[i + k + len / 2] * wIm + im[i + k + len / 2] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + len / 2] = uRe - vRe
                    im[i + k + len / 2] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    companion object {
        private const val SAMPLE_RATE = CailinConstants.MIC_SAMPLE_RATE
        private const val FRAME_SIZE = 400 // 25 ms
        private const val FRAME_HOP = 160 // 10 ms
        private const val FFT_SIZE = 512
        private const val NUM_MEL_FILTERS = 26
        private const val NUM_MFCC = 13
        private const val MIN_VOICED_FRAMES = 7
        private const val FOCUSED_WAKE_BYTES = SAMPLE_RATE * 2 * 14 / 10 // 1.4s trailing wake window

        private val HAMMING_WINDOW: FloatArray by lazy {
            FloatArray(FRAME_SIZE) { n ->
                (0.54 - 0.46 * cos(2.0 * PI * n / (FRAME_SIZE - 1))).toFloat()
            }
        }

        private val MEL_FILTERBANK: Array<FloatArray> by lazy {
            fun hzToMel(hz: Double) = 2595.0 * log10(1.0 + hz / 700.0)
            fun melToHz(mel: Double) = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

            val lowMel = hzToMel(300.0)
            val highMel = hzToMel(7600.0)
            val melPoints = DoubleArray(NUM_MEL_FILTERS + 2) { i ->
                lowMel + (highMel - lowMel) * i / (NUM_MEL_FILTERS + 1)
            }
            val bins = IntArray(melPoints.size) { i ->
                ((FFT_SIZE + 1) * melToHz(melPoints[i]) / SAMPLE_RATE).toInt()
                    .coerceIn(0, FFT_SIZE / 2)
            }
            Array(NUM_MEL_FILTERS) { m ->
                val filter = FloatArray(FFT_SIZE / 2 + 1)
                val left = bins[m]
                val center = bins[m + 1]
                val right = bins[m + 2]
                if (center > left) {
                    for (k in left until center) {
                        filter[k] = (k - left).toFloat() / (center - left)
                    }
                }
                if (right > center) {
                    for (k in center..min(right, FFT_SIZE / 2)) {
                        filter[k] = (right - k).toFloat() / (right - center)
                    }
                }
                filter
            }
        }

        private val DCT_MATRIX: Array<FloatArray> by lazy {
            Array(NUM_MFCC) { idx ->
                val c = idx + 1
                FloatArray(NUM_MEL_FILTERS) { m ->
                    cos(PI * c * (m + 0.5) / NUM_MEL_FILTERS).toFloat()
                }
            }
        }

        /**
         * Captures a short mono 16 kHz PCM clip for voiceprint enrollment/testing.
         */
        @SuppressLint("MissingPermission")
        fun captureSampleBlocking(
            durationMs: Long = 2_400L,
            onLevel: (Float) -> Unit = {}
        ): ByteArray? {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val sources = listOf(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC
            )
            var record: AudioRecord? = null
            var usedSource = MediaRecorder.AudioSource.VOICE_RECOGNITION
            for (src in sources) {
                val candidate = runCatching {
                    AudioRecord(
                        src,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf
                    )
                }.getOrNull() ?: continue
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    runCatching { candidate.startRecording() }
                    if (candidate.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        record = candidate
                        usedSource = src
                        break
                    }
                }
                runCatching { candidate.stop() }
                candidate.release()
            }
            val activeRecord = record ?: return null
            val ns = if (usedSource == MediaRecorder.AudioSource.MIC && NoiseSuppressor.isAvailable()) {
                runCatching { NoiseSuppressor.create(activeRecord.audioSessionId)?.apply { enabled = true } }.getOrNull()
            } else null

            val totalBytes = ((SAMPLE_RATE * 2) * durationMs / 1000L).toInt()
            val out = ByteArray(totalBytes)
            var written = 0
            val buf = ByteArray(1280)
            try {
                while (written < totalBytes) {
                    val toRead = min(buf.size, totalBytes - written)
                    val read = activeRecord.read(buf, 0, toRead)
                    if (read <= 0) break
                    System.arraycopy(buf, 0, out, written, read)
                    written += read
                    onLevel(computeLevel(buf, read))
                }
            } finally {
                runCatching { ns?.release() }
                runCatching { activeRecord.stop() }
                runCatching { activeRecord.release() }
                onLevel(0f)
            }
            return if (written >= totalBytes / 2) out.copyOf(written) else null
        }

        private fun computeLevel(bytes: ByteArray, length: Int): Float {
            var sumSq = 0.0
            var count = 0
            var i = 0
            while (i + 1 < length) {
                val sample = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort()
                val norm = sample / 32768.0
                sumSq += norm * norm
                count++
                i += 2
            }
            if (count == 0) return 0f
            return (sqrt(sumSq / count).toFloat() * 3.8f).coerceIn(0f, 1f)
        }
    }
}
