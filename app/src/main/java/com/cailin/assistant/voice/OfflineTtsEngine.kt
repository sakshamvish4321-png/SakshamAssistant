package com.cailin.assistant.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sin

data class TtsVoiceDiagnostics(
    val ready: Boolean = false,
    val offlineEnglishAvailable: Boolean = false,
    val offlineHindiAvailable: Boolean = false,
    val activeVoiceName: String = "unavailable"
)

/**
 * Offline-capable Android TextToSpeech engine with natural female voice preference,
 * Hindi/English/Hinglish locale selection, and sentence-level streaming.
 */
class OfflineTtsEngine(
    context: Context,
    private val scope: CoroutineScope,
    private val onAudioLevel: (Float) -> Unit,
    private val onSpeakingChanged: (Boolean) -> Unit,
    private val onAllDone: () -> Unit
) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private val initialized = AtomicBoolean(false)
    private val pendingUtterances = ConcurrentHashMap.newKeySet<String>()
    private val preInitLock = Any()
    private val preInitSegments = mutableListOf<Pair<String, Boolean>>()
    private val speaking = AtomicBoolean(false)
    private var levelPulseJob: Job? = null
    private var safetyTimeoutJob: Job? = null

    private val _diagnostics = MutableStateFlow(TtsVoiceDiagnostics())
    val diagnostics: StateFlow<TtsVoiceDiagnostics> = _diagnostics.asStateFlow()

    @Volatile
    private var cachedOfflineEnVoice: Voice? = null

    @Volatile
    private var cachedOfflineHiVoice: Voice? = null

    @Volatile
    private var basePitch: Float = 1.04f

    @Volatile
    private var baseSpeed: Float = 1.0f

    @Volatile
    var callAudioSuppressed: Boolean = false

    init {
        initEngine()
    }

    private fun initEngine() {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                initialized.set(true)
                configureVoices()
                attachListener()
                val queued = synchronized(preInitLock) {
                    val copy = preInitSegments.toList()
                    preInitSegments.clear()
                    copy
                }
                for ((text, flush) in queued) {
                    speakSegment(text, flushQueue = flush)
                }
            } else {
                initialized.set(false)
                _diagnostics.value = TtsVoiceDiagnostics(ready = false, activeVoiceName = "tts init failed")
                val hadPending = synchronized(preInitLock) {
                    val nonEmpty = preInitSegments.isNotEmpty()
                    preInitSegments.clear()
                    nonEmpty
                }
                if (hadPending) {
                    finishSpeaking(notifyDone = true)
                }
            }
        }
    }

    private fun configureVoices() {
        val engine = tts ?: return
        engine.setPitch(basePitch)
        engine.setSpeechRate(baseSpeed)

        val voices = runCatching { engine.voices.orEmpty() }.getOrDefault(emptySet())
        val offlineVoices = voices.filter { !it.isNetworkConnectionRequired }

        cachedOfflineEnVoice = pickBestFemaleVoice(
            offlineVoices.filter {
                it.locale.language.equals("en", ignoreCase = true)
            },
            preferredCountries = listOf("IN", "US", "GB")
        )
        cachedOfflineHiVoice = pickBestFemaleVoice(
            offlineVoices.filter {
                it.locale.language.equals("hi", ignoreCase = true)
            },
            preferredCountries = listOf("IN")
        )

        val primary = cachedOfflineEnVoice ?: cachedOfflineHiVoice
        if (primary != null) {
            runCatching { engine.voice = primary }
        } else {
            runCatching { engine.language = Locale("en", "IN") }
        }

        val enOk = cachedOfflineEnVoice != null || isLocaleAvailableOffline(engine, Locale("en", "IN")) ||
            isLocaleAvailableOffline(engine, Locale.US)
        val hiOk = cachedOfflineHiVoice != null || isLocaleAvailableOffline(engine, Locale("hi", "IN"))

        _diagnostics.value = TtsVoiceDiagnostics(
            ready = true,
            offlineEnglishAvailable = enOk,
            offlineHindiAvailable = hiOk,
            activeVoiceName = primary?.name ?: engine.defaultVoice?.name ?: "system default"
        )
    }

    private fun isLocaleAvailableOffline(engine: TextToSpeech, locale: Locale): Boolean {
        val res = runCatching { engine.isLanguageAvailable(locale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        return res >= TextToSpeech.LANG_AVAILABLE
    }

    private fun pickBestFemaleVoice(candidates: List<Voice>, preferredCountries: List<String>): Voice? {
        if (candidates.isEmpty()) return null
        return candidates.maxByOrNull { v ->
            var score = 0
            val name = v.name.lowercase()
            if (!v.isNetworkConnectionRequired) score += 100
            if (name.contains("female") || name.contains("sfg") || name.contains("ene") ||
                name.contains("hie") || name.contains("iob") || name.contains("tpf") ||
                name.contains("neural") || name.contains("local")
            ) {
                score += 20
            }
            if (name.contains("male") && !name.contains("female")) score -= 30
            val countryIdx = preferredCountries.indexOfFirst { it.equals(v.locale.country, ignoreCase = true) }
            if (countryIdx >= 0) score += (preferredCountries.size - countryIdx) * 10
            if (v.quality >= Voice.QUALITY_HIGH) score += 8
            score
        }
    }

    private fun attachListener() {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (!speaking.getAndSet(true)) {
                    onSpeakingChanged(true)
                    startAudioPulse()
                }
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId != null) pendingUtterances.remove(utteranceId)
                if (pendingUtterances.isEmpty()) {
                    finishSpeaking()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId != null) pendingUtterances.remove(utteranceId)
                if (pendingUtterances.isEmpty()) {
                    finishSpeaking()
                }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId != null) pendingUtterances.remove(utteranceId)
                if (pendingUtterances.isEmpty()) {
                    finishSpeaking()
                }
            }
        })
    }

    fun setBaseVoiceSettings(speed: Float, pitch: Float) {
        baseSpeed = speed.coerceIn(0.70f, 1.40f)
        basePitch = pitch.coerceIn(0.80f, 1.25f)
        val engine = tts ?: return
        runCatching {
            engine.setSpeechRate(baseSpeed)
            engine.setPitch(basePitch)
        }
    }

    fun setEmotionProfile(emotion: DetectedEmotion) {
        val engine = tts ?: return
        runCatching {
            val pitchDelta = emotion.ttsPitch - 1.04f
            val rateDelta = emotion.ttsRate - 1.0f
            engine.setPitch((basePitch + pitchDelta).coerceIn(0.75f, 1.35f))
            engine.setSpeechRate((baseSpeed + rateDelta).coerceIn(0.65f, 1.45f))
        }
    }

    fun speakSegment(text: String, flushQueue: Boolean = false) {
        val clean = sanitizeForSpeech(text)
        if (callAudioSuppressed || clean.isEmpty()) {
            if (pendingUtterances.isEmpty()) finishSpeaking(notifyDone = true)
            return
        }
        scheduleSafetyTimeout()
        if (!initialized.get()) {
            synchronized(preInitLock) {
                if (flushQueue) preInitSegments.clear()
                preInitSegments.add(clean to flushQueue)
            }
            return
        }
        val engine = tts ?: run {
            finishSpeaking(notifyDone = true)
            return
        }

        if (flushQueue) {
            pendingUtterances.clear()
        }

        // Switch voice cleanly between Hindi Devanagari and English/Hinglish.
        val hasDevanagari = clean.any { it in '\u0900'..'\u097F' }
        if (hasDevanagari && cachedOfflineHiVoice != null) {
            runCatching { engine.voice = cachedOfflineHiVoice }
        } else if (cachedOfflineEnVoice != null) {
            runCatching { engine.voice = cachedOfflineEnVoice }
        }

        val id = UUID.randomUUID().toString()
        pendingUtterances.add(id)
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id)
        }
        val mode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val speakRes = runCatching { engine.speak(clean, mode, params, id) }.getOrDefault(TextToSpeech.ERROR)
        if (speakRes != TextToSpeech.SUCCESS) {
            pendingUtterances.remove(id)
            if (pendingUtterances.isEmpty()) {
                finishSpeaking(notifyDone = true)
            }
        }
    }

    fun interrupt() {
        pendingUtterances.clear()
        runCatching { tts?.stop() }
        finishSpeaking(notifyDone = false)
    }

    fun isSpeaking(): Boolean = speaking.get() || pendingUtterances.isNotEmpty()

    fun refreshDiagnostics() {
        if (initialized.get()) {
            configureVoices()
        }
    }

    private fun scheduleSafetyTimeout() {
        safetyTimeoutJob?.cancel()
        safetyTimeoutJob = scope.launch {
            delay(15_000L)
            pendingUtterances.clear()
            synchronized(preInitLock) { preInitSegments.clear() }
            finishSpeaking(notifyDone = true)
        }
    }

    private fun finishSpeaking(notifyDone: Boolean = true) {
        safetyTimeoutJob?.cancel()
        safetyTimeoutJob = null
        levelPulseJob?.cancel()
        levelPulseJob = null
        val wasSpeaking = speaking.getAndSet(false)
        onAudioLevel(0f)
        if (wasSpeaking) {
            onSpeakingChanged(false)
        }
        if (notifyDone) {
            onAllDone()
        }
    }

    private fun startAudioPulse() {
        levelPulseJob?.cancel()
        levelPulseJob = scope.launch {
            var phase = 0f
            while (isActive && speaking.get()) {
                phase += 0.42f
                val lvl = (0.35f + 0.35f * ((sin(phase) + 1f) * 0.5f)).coerceIn(0.15f, 0.85f)
                onAudioLevel(lvl)
                delay(55)
            }
        }
    }

    private fun sanitizeForSpeech(raw: String): String {
        return raw
            .replace("*", "")
            .replace("#", "")
            .replace("`", "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun shutdown() {
        interrupt()
        runCatching { tts?.shutdown() }
        tts = null
        initialized.set(false)
    }
}
