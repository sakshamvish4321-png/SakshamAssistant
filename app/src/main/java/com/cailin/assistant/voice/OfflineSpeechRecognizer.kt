package com.cailin.assistant.voice

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.google.gson.JsonParser
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.wake.VoskModelLoader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

data class SttOfflineDiagnostics(
    val androidRecognizerAvailable: Boolean = false,
    val onDeviceRecognizerSupported: Boolean = false,
    val voskEnglishFallbackReady: Boolean = false,
    val activeBackendLabel: String = "checking"
)

/**
 * Offline-first Speech-to-Text engine:
 * 1. Uses Android on-device SpeechRecognizer (supports en-IN, en-US, hi-IN when offline packs exist).
 * 2. Automatically falls back to bundled offline Vosk dictation with VAD end-of-speech
 *    if Android on-device speech packs are unavailable on the device.
 */
class OfflineSpeechRecognizer(
    context: Context,
    private val onTranscript: (String) -> Unit,
    private val onPartialTranscript: (String) -> Unit,
    private val onAudioLevel: (Float) -> Unit,
    private val onTimeoutOrSilence: () -> Unit,
    private val onError: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listening = AtomicBoolean(false)
    private val voskLock = Any()

    private var androidRecognizer: SpeechRecognizer? = null
    private var voskRecord: AudioRecord? = null
    private var voskRecognizer: Recognizer? = null
    private var voskThread: Thread? = null

    private val _diagnostics = MutableStateFlow(SttOfflineDiagnostics())
    val diagnostics: StateFlow<SttOfflineDiagnostics> = _diagnostics.asStateFlow()

    @Volatile
    private var forceVoskFallback = false

    init {
        refreshDiagnostics()
    }

    fun refreshDiagnostics() {
        val standardAvail = SpeechRecognizer.isRecognitionAvailable(appContext)
        val onDeviceAvail = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) }.getOrDefault(false)
        } else {
            false
        }
        val voskReady = VoskModelLoader.isReady(appContext)
        val activeLabel = when {
            onDeviceAvail -> "android on-device + vosk"
            standardAvail -> "android offline + vosk"
            voskReady -> "vosk offline (en)"
            else -> "unavailable"
        }
        _diagnostics.value = SttOfflineDiagnostics(
            androidRecognizerAvailable = standardAvail,
            onDeviceRecognizerSupported = onDeviceAvail,
            voskEnglishFallbackReady = voskReady,
            activeBackendLabel = activeLabel
        )
    }

    fun startListening(languageTag: String) {
        stopListening()
        listening.set(true)

        val useAndroidOnDevice = !forceVoskFallback && (
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) ||
                SpeechRecognizer.isRecognitionAvailable(appContext)
            )

        if (useAndroidOnDevice) {
            startAndroidRecognizer(languageTag)
        } else {
            startVoskDictation()
        }
    }

    fun stopListening() {
        listening.set(false)
        onAudioLevel(0f)
        mainHandler.post {
            runCatching { androidRecognizer?.cancel() }
            runCatching { androidRecognizer?.destroy() }
            androidRecognizer = null
        }
        stopVoskInternal()
    }

    private fun startAndroidRecognizer(languageTag: String) {
        mainHandler.post {
            if (!listening.get()) return@post
            val recognizer = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
                ) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(appContext)
                }
            }.getOrNull()

            if (recognizer == null) {
                startVoskDictation()
                return@post
            }

            androidRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {
                    if (!listening.get()) return
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    onAudioLevel(normalized)
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    onAudioLevel(0f)
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!listening.get()) return
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) onPartialTranscript(partial)
                }

                override fun onResults(results: Bundle?) {
                    if (!listening.getAndSet(false)) return
                    onAudioLevel(0f)
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    cleanupAndroidRecognizer()
                    if (text.isNotEmpty()) {
                        onTranscript(text)
                    } else {
                        onTimeoutOrSilence()
                    }
                }

                override fun onError(error: Int) {
                    if (!listening.get()) return
                    cleanupAndroidRecognizer()
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                            listening.set(false)
                            onAudioLevel(0f)
                            onTimeoutOrSilence()
                        }
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                        SpeechRecognizer.ERROR_SERVER,
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                            // Offline pack missing or unreachable: seamlessly fall back to bundled Vosk.
                            forceVoskFallback = true
                            startVoskDictation()
                        }
                        else -> {
                            forceVoskFallback = true
                            startVoskDictation()
                        }
                    }
                }
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
                val lang = when (languageTag.lowercase()) {
                    "hi-in", "hi" -> "hi-IN"
                    "en-us" -> "en-US"
                    "en-in" -> "en-IN"
                    else -> "en-IN" // en-IN handles English + Hinglish naturally on Android offline packs
                }
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
            }

            runCatching {
                recognizer.startListening(intent)
            }.onFailure {
                cleanupAndroidRecognizer()
                startVoskDictation()
            }
        }
    }

    private fun cleanupAndroidRecognizer() {
        runCatching { androidRecognizer?.destroy() }
        androidRecognizer = null
    }

    @SuppressLint("MissingPermission")
    private fun startVoskDictation() {
        synchronized(voskLock) {
            if (!listening.get()) return
            val model = VoskModelLoader.load(appContext)
            if (model == null) {
                listening.set(false)
                onError("offline speech model unavailable")
                return
            }
            val rec = runCatching {
                Recognizer(model, CailinConstants.MIC_SAMPLE_RATE.toFloat())
            }.getOrNull()
            if (rec == null) {
                listening.set(false)
                onError("speech recognizer failed")
                return
            }

            val minBuf = AudioRecord.getMinBufferSize(
                CailinConstants.MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val record = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    CailinConstants.MIC_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
            }.getOrNull()

            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                record?.release()
                rec.close()
                listening.set(false)
                onError("mic unavailable")
                return
            }

            runCatching { record.startRecording() }
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                runCatching { record.stop() }
                record.release()
                rec.close()
                listening.set(false)
                onError("mic busy")
                return
            }

            voskRecognizer = rec
            voskRecord = record

            voskThread = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val buf = ByteArray(2048)
                var heardSpeech = false
                var lastSpeechMs = System.currentTimeMillis()
                val startMs = lastSpeechMs

                while (listening.get()) {
                    val read = record.read(buf, 0, buf.size)
                    if (read <= 0) {
                        if (read < 0) break
                        continue
                    }

                    val rms = computeRms(buf, read)
                    onAudioLevel((rms * 4.2f).coerceIn(0f, 1f))
                    val now = System.currentTimeMillis()
                    if (rms > 0.045f) {
                        heardSpeech = true
                        lastSpeechMs = now
                    }

                    val isFinal = runCatching { rec.acceptWaveForm(buf, read) }.getOrDefault(false)
                    if (isFinal) {
                        val txt = extractText(runCatching { rec.result }.getOrDefault(""), "text")
                        if (txt.isNotEmpty()) {
                            listening.set(false)
                            onAudioLevel(0f)
                            onTranscript(txt)
                            return@Thread
                        }
                    } else {
                        val partial = extractText(runCatching { rec.partialResult }.getOrDefault(""), "partial")
                        if (partial.isNotEmpty()) {
                            heardSpeech = true
                            lastSpeechMs = now
                            onPartialTranscript(partial)
                        }
                    }

                    // VAD end-of-speech after user finishes speaking
                    if (heardSpeech && now - lastSpeechMs > 1050L) {
                        val finalTxt = extractText(runCatching { rec.finalResult }.getOrDefault(""), "text")
                        listening.set(false)
                        onAudioLevel(0f)
                        if (finalTxt.isNotEmpty()) {
                            onTranscript(finalTxt)
                        } else {
                            onTimeoutOrSilence()
                        }
                        return@Thread
                    }

                    // Total silence timeout
                    if (!heardSpeech && now - startMs > 8500L) {
                        listening.set(false)
                        onAudioLevel(0f)
                        onTimeoutOrSilence()
                        return@Thread
                    }
                }
            }, "CailinVoskStt").also { it.start() }
        }
    }

    private fun stopVoskInternal() {
        val t: Thread?
        val rec: Recognizer?
        val record: AudioRecord?
        synchronized(voskLock) {
            t = voskThread
            voskThread = null
            rec = voskRecognizer
            voskRecognizer = null
            record = voskRecord
            voskRecord = null
            runCatching { record?.stop() }
        }
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(600) }
        }
        runCatching { record?.release() }
        runCatching { rec?.close() }
    }

    private fun extractText(json: String, field: String): String {
        if (json.isBlank()) return ""
        return runCatching {
            JsonParser.parseString(json).asJsonObject
                .get(field)?.asString
                ?.trim()
                .orEmpty()
        }.getOrDefault("")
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
}
