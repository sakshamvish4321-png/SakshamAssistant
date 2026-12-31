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
    private var voskSession: VoskDictationSession? = null
    private var voskThread: Thread? = null

    private class VoskDictationSession(
        val record: AudioRecord,
        private val recognizer: Recognizer
    ) {
        private val recLock = Any()
        private val recClosed = AtomicBoolean(false)
        private val recordReleased = AtomicBoolean(false)

        fun acceptWaveForm(buf: ByteArray, read: Int): Boolean = synchronized(recLock) {
            if (recClosed.get()) return false
            runCatching { recognizer.acceptWaveForm(buf, read) }.getOrDefault(false)
        }

        fun readTextField(field: String, resultType: String): String = synchronized(recLock) {
            if (recClosed.get()) return ""
            val json = runCatching {
                when (resultType) {
                    "result" -> recognizer.result
                    "final" -> recognizer.finalResult
                    else -> recognizer.partialResult
                }
            }.getOrDefault("")
            if (json.isBlank()) return ""
            runCatching {
                JsonParser.parseString(json).asJsonObject
                    .get(field)?.asString
                    ?.trim()
                    .orEmpty()
            }.getOrDefault("")
        }

        fun stopRecordingOnly() {
            runCatching { record.stop() }
        }

        fun releaseOnce() {
            if (recordReleased.compareAndSet(false, true)) {
                runCatching { record.stop() }
                runCatching { record.release() }
            }
            synchronized(recLock) {
                if (recClosed.compareAndSet(false, true)) {
                    runCatching { recognizer.close() }
                }
            }
        }
    }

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
            launchVoskDictationAsync()
        }
    }

    private fun launchVoskDictationAsync() {
        Thread({ startVoskDictation() }, "CailinVoskSttInit").start()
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
                launchVoskDictationAsync()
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
                            launchVoskDictationAsync()
                        }
                        else -> {
                            forceVoskFallback = true
                            launchVoskDictationAsync()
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
                launchVoskDictationAsync()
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

            var record: AudioRecord? = null
            repeat(3) { attempt ->
                val sources = listOf(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    MediaRecorder.AudioSource.MIC
                )
                for (src in sources) {
                    val candidate = runCatching {
                        AudioRecord(
                            src,
                            CailinConstants.MIC_SAMPLE_RATE,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            minBuf
                        )
                    }.getOrNull() ?: continue
                    if (candidate.state != AudioRecord.STATE_INITIALIZED) {
                        candidate.release()
                        continue
                    }
                    runCatching { candidate.startRecording() }
                    if (candidate.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        record = candidate
                        break
                    }
                    runCatching { candidate.stop() }
                    candidate.release()
                }
                if (record != null) return@repeat
                if (attempt < 2) runCatching { Thread.sleep(60L) }
            }

            if (record == null) {
                rec.close()
                listening.set(false)
                onError("mic busy")
                return
            }

            val session = VoskDictationSession(record, rec)
            voskSession = session

            voskThread = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val buf = ByteArray(2048)
                var heardSpeech = false
                var lastSpeechMs = System.currentTimeMillis()
                val startMs = lastSpeechMs

                try {
                    while (listening.get()) {
                        val read = session.record.read(buf, 0, buf.size)
                        if (read <= 0) {
                            if (read < 0) break
                            continue
                        }

                        val rms = computeRms(buf, read)
                        onAudioLevel((rms * 4.2f).coerceIn(0f, 1f))
                        val now = System.currentTimeMillis()
                        if (rms > 0.012f) {
                            heardSpeech = true
                            lastSpeechMs = now
                        }

                        val isFinal = session.acceptWaveForm(buf, read)
                        if (isFinal) {
                            val txt = session.readTextField("text", "result")
                            if (txt.isNotEmpty()) {
                                listening.set(false)
                                onAudioLevel(0f)
                                onTranscript(txt)
                                return@Thread
                            }
                        } else {
                            val partial = session.readTextField("partial", "partial")
                            if (partial.isNotEmpty()) {
                                heardSpeech = true
                                lastSpeechMs = now
                                onPartialTranscript(partial)
                            }
                        }

                        // VAD end-of-speech after user finishes speaking
                        if (heardSpeech && now - lastSpeechMs > 1050L) {
                            val finalTxt = session.readTextField("text", "final")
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
                } finally {
                    synchronized(voskLock) {
                        if (voskSession === session) voskSession = null
                        if (voskThread === Thread.currentThread()) voskThread = null
                    }
                    session.releaseOnce()
                }
            }, "CailinVoskStt").also { it.start() }
        }
    }

    private fun stopVoskInternal() {
        val t: Thread?
        val session: VoskDictationSession?
        synchronized(voskLock) {
            t = voskThread
            voskThread = null
            session = voskSession
            voskSession = null
            session?.stopRecordingOnly()
        }
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(1_500) }
        }
        session?.releaseOnce()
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
