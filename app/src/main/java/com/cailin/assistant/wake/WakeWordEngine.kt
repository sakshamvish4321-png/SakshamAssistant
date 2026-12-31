package com.cailin.assistant.wake

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.data.WakeListeningMode
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min
import kotlin.math.sqrt

data class WakeEngineStatus(
    val running: Boolean = false,
    val statusText: String = "idle",
    val activePhrasesCount: Int = 0,
    val lastMatchedPhrase: String = "",
    val lastDetectedAtMs: Long = 0L,
    val listeningMode: WakeListeningMode = WakeListeningMode.ALWAYS_ON
)

data class WakeMatchResult(
    val rawMatched: String,
    val normalizedPhrase: String,
    val trailingCommand: String = ""
)

/**
 * Pure Kotlin offline wake-word matcher with expanded phonetic Cailin/Gemini aliases,
 * Levenshtein fuzzy matching, and trailing-command extraction for zero-gap "OK Google"-style commands.
 */
object WakePhraseMatcher {

    private val heyPrimaryPrefixes: Set<String> = setOf("hey", "hay", "ey", "eh", "aye")
    private val heyWeakPrefixes: Set<String> = setOf("a", "he")
    private val okPrefixes: Set<String> = setOf("ok", "okay")
    private val hiPrefixes: Set<String> = setOf("hi", "high")
    private val helloPrefixes: Set<String> = setOf("hello")
    private val sunoPrefixes: Set<String> = setOf("suno", "sun", "soon")

    private val strongStandaloneCailinAliases: Set<String> = setOf(
        "cailin", "cailon", "caitlin", "kaelin", "kalin", "kailin", "cailyn", "caylin",
        "kaylin", "kaelen", "kaelyn", "katelyn", "katelynn", "kayleen", "keelan", "keelin",
        "kalon", "kaylon", "caylon", "kaelon", "caelon", "cailan", "kaylan", "caylan",
        "kaelan", "kailon"
    )

    private val prefixCailinTokens: Set<String> = strongStandaloneCailinAliases + setOf(
        "colin", "kellen", "kellan", "cullen", "kelly", "calling", "carlin", "callum", "kylin",
        "kaylen", "kalen", "calen", "kalan", "callan", "callen", "keeling", "killian",
        "hailey", "haley", "kayla", "kaylee", "kayleigh", "caylee", "kellee", "kelli", "kellie",
        "carleen", "carlene", "aileen", "celine", "cayla", "kylie", "galen", "gaylen",
        "allen", "helen", "ellen", "kevin", "calvin", "cail", "kael", "kail"
    )

    private val multiTokenCailinSuffixes: List<Pair<String, String>> = listOf(
        "kay" to "lin",
        "kay" to "lynn",
        "kay" to "len",
        "kay" to "leen",
        "kay" to "lon",
        "kay" to "lee",
        "cay" to "lin",
        "cay" to "len",
        "cay" to "lon",
        "k" to "lin",
        "k" to "lynn",
        "k" to "len",
        "k" to "line",
        "k" to "lon",
        "que" to "lin",
        "c" to "lin",
        "c" to "len",
        "c" to "line",
        "c" to "lon",
        "kael" to "in",
        "cail" to "in",
        "cal" to "in",
        "call" to "in",
        "call" to "on"
    )

    private val geminiAliases: Set<String> = setOf(
        "gemini", "jemini", "jiminy"
    )

    private fun phoneticSkeleton(word: String): String = word
        .replace("ph", "f")
        .replace("ck", "k")
        .replace('k', 'c')
        .replace("ae", "ai")
        .replace("ay", "ai")
        .replace("ey", "ai")
        .replace('y', 'i')
        .replace("ee", "i")
        .replace("ll", "l")
        .replace("nn", "n")

    private fun isCailinLike(token: String, strictOnly: Boolean = false): Boolean {
        if (token in strongStandaloneCailinAliases) return true
        if (strictOnly) {
            return token.length >= 5 && (
                levenshtein(token, "cailin") <= 1 ||
                    levenshtein(token, "cailon") <= 1 ||
                    levenshtein(token, "caitlin") <= 1
                )
        }
        if (token in prefixCailinTokens) return true
        if (token.length < 5) return false
        if (levenshtein(token, "cailin") <= 1 ||
            levenshtein(token, "cailon") <= 1 ||
            levenshtein(token, "caitlin") <= 1
        ) return true
        val skel = phoneticSkeleton(token)
        return skel.startsWith('c') && (
            levenshtein(skel, "cailin") <= 1 ||
                levenshtein(skel, "cailon") <= 1 ||
                levenshtein(skel, "caitlin") <= 1
            )
    }

    private fun isGeminiLike(token: String): Boolean {
        if (token in geminiAliases) return true
        return token.length >= 5 && levenshtein(token, "gemini") <= 1
    }

    private val nonWordRegex = Regex("[^a-z0-9\\s]")
    private val spaceRegex = Regex("\\s+")
    private val okSplitRegex = Regex("\\bo\\s+k\\b")

    fun normalizeText(raw: String): String =
        raw.lowercase()
            .replace(nonWordRegex, " ")
            .replace(spaceRegex, " ")
            .replace(okSplitRegex, "ok")
            .trim()

    fun findMatch(
        heardRaw: String,
        configuredPhrases: List<String>
    ): Pair<String, String>? =
        findMatchWithTrailing(heardRaw, configuredPhrases)
            ?.let { it.rawMatched to it.normalizedPhrase }

    fun findMatchWithTrailing(
        heardRaw: String,
        configuredPhrases: List<String>
    ): WakeMatchResult? {
        val heard = normalizeText(heardRaw)
        if (heard.isBlank()) return null

        val cleanConfigured = configuredPhrases.map { normalizeText(it) }.filter { it.isNotBlank() }
        if (cleanConfigured.isEmpty()) return null

        val tokens = heard.split(' ').filter { it.isNotBlank() }

        // 1. Direct phrase boundary check for all configured phrases
        for (phrase in cleanConfigured) {
            val pTokens = phrase.split(' ').filter { it.isNotBlank() }
            val startIdx = indexOfSublist(tokens, pTokens)
            if (startIdx >= 0) {
                val trailing = tokens.drop(startIdx + pTokens.size).joinToString(" ")
                return WakeMatchResult(phrase, phrase, trailing)
            }
        }

        val allowHeyCailin = cleanConfigured.any { it == "hey cailin" }
        val allowOkCailin = cleanConfigured.any { it == "ok cailin" || it == "okay cailin" }
        val allowHiCailin = cleanConfigured.any { it == "hi cailin" }
        val allowHelloCailin = cleanConfigured.any { it == "hello cailin" }
        val allowSunoCailin = cleanConfigured.any { it == "suno cailin" || it == "sun cailin" }
        val allowStandaloneCailin = cleanConfigured.any { it == "cailin" }

        val allowedPrimaryPrefixes = buildSet {
            if (allowHeyCailin) addAll(heyPrimaryPrefixes)
            if (allowOkCailin) addAll(okPrefixes)
            if (allowHiCailin) addAll(hiPrefixes)
            if (allowHelloCailin) addAll(helloPrefixes)
            if (allowSunoCailin) addAll(sunoPrefixes)
        }

        val allowHeyGemini = cleanConfigured.any { it == "hey gemini" }
        val allowOkGemini = cleanConfigured.any { it == "ok gemini" || it == "okay gemini" }

        // 2. Prefix-strict phonetic & fuzzy matching for configured Cailin / Gemini wake phrases
        if (allowedPrimaryPrefixes.isNotEmpty() || allowHeyCailin || allowStandaloneCailin) {
            for (i in tokens.indices) {
                val tok = tokens[i]
                if (i + 1 < tokens.size) {
                    val next = tokens[i + 1]
                    val isPrimaryPrefix = tok in allowedPrimaryPrefixes
                    val isWeakHeyPrefix = allowHeyCailin && tok in heyWeakPrefixes
                    if (isPrimaryPrefix && isCailinLike(next, strictOnly = false)) {
                        val trailing = tokens.drop(i + 2).joinToString(" ")
                        return WakeMatchResult("$tok $next", normalizePrefix(tok), trailing)
                    }
                    if (isWeakHeyPrefix && isCailinLike(next, strictOnly = true)) {
                        val trailing = tokens.drop(i + 2).joinToString(" ")
                        return WakeMatchResult("$tok $next", "hey cailin", trailing)
                    }
                    if (isPrimaryPrefix && i + 2 < tokens.size) {
                        val two = next to tokens[i + 2]
                        if (two in multiTokenCailinSuffixes) {
                            val trailing = tokens.drop(i + 3).joinToString(" ")
                            return WakeMatchResult(
                                "$tok ${two.first} ${two.second}",
                                normalizePrefix(tok),
                                trailing
                            )
                        }
                    }
                }
                if (allowStandaloneCailin && (tok in strongStandaloneCailinAliases ||
                        (tok.length >= 5 && levenshtein(tok, "cailin") <= 1))
                ) {
                    val trailing = tokens.drop(i + 1).joinToString(" ")
                    return WakeMatchResult(tok, "cailin", trailing)
                }
                if (allowStandaloneCailin && i + 1 < tokens.size && (tok to tokens[i + 1]) in multiTokenCailinSuffixes) {
                    val trailing = tokens.drop(i + 2).joinToString(" ")
                    return WakeMatchResult("$tok ${tokens[i + 1]}", "cailin", trailing)
                }
            }
        }

        if (allowHeyGemini || allowOkGemini) {
            for (i in tokens.indices) {
                val tok = tokens[i]
                val matchesHeyGemini = allowHeyGemini && tok in heyPrimaryPrefixes
                val matchesOkGemini = allowOkGemini && tok in okPrefixes
                if ((matchesHeyGemini || matchesOkGemini) && i + 1 < tokens.size && isGeminiLike(tokens[i + 1])) {
                    val trailing = tokens.drop(i + 2).joinToString(" ")
                    val norm = if (tok in okPrefixes) "ok gemini" else "hey gemini"
                    return WakeMatchResult("$tok ${tokens[i + 1]}", norm, trailing)
                }
            }
        }

        // 3. Token-level fuzzy match for custom user wake phrases (e.g. "hey nova", "ok google")
        for (phrase in cleanConfigured) {
            if (phrase.contains("cailin")) continue
            val pTokens = phrase.split(' ').filter { it.isNotBlank() }
            if (pTokens.isEmpty() || tokens.size < pTokens.size) continue
            for (start in 0..(tokens.size - pTokens.size)) {
                var allMatched = true
                for (j in pTokens.indices) {
                    val expected = pTokens[j]
                    val actual = tokens[start + j]
                    val maxDist = if (expected.length >= 5) 1 else 0
                    val okVariant = (expected == "ok" && actual == "okay") || (expected == "okay" && actual == "ok")
                    if (!okVariant && actual != expected && levenshtein(actual, expected) > maxDist) {
                        allMatched = false
                        break
                    }
                }
                if (allMatched) {
                    val rawMatched = tokens.subList(start, start + pTokens.size).joinToString(" ")
                    val trailing = tokens.drop(start + pTokens.size).joinToString(" ")
                    return WakeMatchResult(rawMatched, phrase, trailing)
                }
            }
        }
        return null
    }

    private fun indexOfSublist(haystack: List<String>, needle: List<String>): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        for (i in 0..(haystack.size - needle.size)) {
            var ok = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    ok = false
                    break
                }
            }
            if (ok) return i
        }
        return -1
    }

    private fun normalizePrefix(prefix: String): String = when (prefix) {
        "hi", "high" -> "hi cailin"
        "hello" -> "hello cailin"
        "ok", "okay" -> "ok cailin"
        "suno", "sun", "soon" -> "suno cailin"
        else -> "hey cailin"
    }

    internal fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }
}

/**
 * Gemini-style instant offline wake word detector:
 * - Runs Vosk full small-model recognizer without brittle OOV grammar drops.
 * - Evaluates partialResult every ~32 ms so "Hey Cailin ..." triggers immediately without waiting for silence.
 * - Releases AudioRecord BEFORE invoking onWakeDetected for near-zero (<10ms) mic handoff to LiveVoiceSession.
 * - Auto-recovers from zero-PCM / busy / stalled mic sources and signals onUnexpectedStop on startup failures too.
 */
class WakeWordEngine(
    context: Context,
    private val wakePhrasesProvider: () -> List<String> = { CailinConstants.WAKE_PHRASES },
    private val sensitivityProvider: () -> Float = { 0.78f },
    private val listeningModeProvider: () -> WakeListeningMode = { WakeListeningMode.ALWAYS_ON },
    private val onUnexpectedStop: (() -> Unit)? = null,
    private val onWakeDetected: (phrase: String, capturedPcm: ByteArray, trailingCommand: String) -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val stateLock = Any()
    private val lastTriggerMs = AtomicLong(0L)

    private var activeSession: VoskSession? = null
    private var worker: Thread? = null

    private val _status = MutableStateFlow(WakeEngineStatus())
    val status: StateFlow<WakeEngineStatus> = _status.asStateFlow()

    private val ringLock = Any()
    private val ringBuffer = ByteArray(RING_BUFFER_BYTES)
    private var ringWritePos = 0
    private var ringFilled = 0

    /**
     * Thread-safe single-owner guard for native Vosk Recognizer & AudioRecord.
     * Supports releasing AudioRecord immediately before firing wake callback.
     */
    private class VoskSession(
        @Volatile var record: AudioRecord,
        private val recognizer: Recognizer,
        @Volatile var noiseSuppressor: NoiseSuppressor?
    ) {
        private val recLock = Any()
        private val recClosed = AtomicBoolean(false)
        private val recordReleased = AtomicBoolean(false)

        fun acceptWaveForm(buffer: ByteArray, length: Int): Boolean = synchronized(recLock) {
            if (recClosed.get()) return false
            runCatching { recognizer.acceptWaveForm(buffer, length) }.getOrDefault(false)
        }

        fun readResultJson(isFinal: Boolean): String = synchronized(recLock) {
            if (recClosed.get()) return ""
            runCatching { if (isFinal) recognizer.result else recognizer.partialResult }.getOrDefault("")
        }

        fun swapRecord(newRecord: AudioRecord, newNs: NoiseSuppressor?) {
            val oldRecord: AudioRecord
            val oldNs: NoiseSuppressor?
            synchronized(recLock) {
                if (recClosed.get()) {
                    runCatching { newNs?.release() }
                    runCatching { newRecord.stop() }
                    runCatching { newRecord.release() }
                    return
                }
                oldRecord = record
                oldNs = noiseSuppressor
                record = newRecord
                noiseSuppressor = newNs
            }
            runCatching { oldRecord.stop() }
            runCatching { oldNs?.release() }
            runCatching { oldRecord.release() }
        }

        fun stopRecordingOnly() {
            runCatching { record.stop() }
        }

        fun releaseRecordOnly() {
            if (recordReleased.compareAndSet(false, true)) {
                val recRef = record
                val nsRef = noiseSuppressor
                noiseSuppressor = null
                runCatching { recRef.stop() }
                runCatching { nsRef?.release() }
                runCatching { recRef.release() }
            }
        }

        fun releaseOnce() {
            releaseRecordOnly()
            synchronized(recLock) {
                if (recClosed.compareAndSet(false, true)) {
                    runCatching { recognizer.close() }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (isRunning()) return true
        if (synchronized(stateLock) { activeSession != null || worker?.isAlive == true }) {
            stop()
        }
        synchronized(stateLock) {
            if (running.get() && worker?.isAlive == true) return true
            if (running.get() && worker?.isAlive != true) {
                running.set(false)
            }

            val mode = listeningModeProvider()
            if (mode == WakeListeningMode.TAP_ONLY) {
                _status.value = _status.value.copy(
                    running = false,
                    statusText = "tap-only mode",
                    listeningMode = mode
                )
                return false
            }

            val configured = wakePhrasesProvider().map { it.trim().lowercase() }.filter { it.isNotBlank() }
            if (configured.isEmpty()) {
                _status.value = _status.value.copy(
                    running = false,
                    statusText = "no wake words enabled",
                    activePhrasesCount = 0
                )
                return false
            }

            val model = VoskModelLoader.load(appContext)
            if (model == null) {
                _status.value = _status.value.copy(running = false, statusText = "vosk model loading")
                DiagnosticLogger.log("Wake", "Vosk model unavailable yet; scheduling retry")
                onUnexpectedStop?.invoke()
                return false
            }

            val rec = runCatching {
                Recognizer(model, CailinConstants.MIC_SAMPLE_RATE.toFloat())
            }.getOrNull() ?: run {
                _status.value = _status.value.copy(running = false, statusText = "recognizer init failed")
                onUnexpectedStop?.invoke()
                return false
            }

            val minBuf = AudioRecord.getMinBufferSize(
                CailinConstants.MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            var preferMicSource = false
            val opened = openMicWithFallback(minBuf, preferMicSource)
            if (opened == null) {
                runCatching { rec.close() }
                _status.value = _status.value.copy(running = false, statusText = "mic busy (retrying)")
                DiagnosticLogger.log("Wake", "AudioRecord busy/unavailable; scheduling auto-retry")
                onUnexpectedStop?.invoke()
                return false
            }
            val (record, usedMicSource) = opened
            val ns = if (usedMicSource == MediaRecorder.AudioSource.MIC) {
                createNoiseSuppressor(record.audioSessionId)
            } else {
                null
            }
            val session = VoskSession(record, rec, ns)
            resetRingBuffer()
            stopRequested.set(false)
            activeSession = session
            running.set(true)
            _status.value = _status.value.copy(
                running = true,
                statusText = if (mode == WakeListeningMode.LOW_POWER) "listening (low-power)" else "listening",
                activePhrasesCount = configured.size,
                listeningMode = mode
            )
            DiagnosticLogger.log("Wake", "Started (${configured.size} phrases, mode=${mode.label})")

            worker = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val chunkBytes = if (mode == WakeListeningMode.LOW_POWER) 2560 else 1024
                val buffer = ByteArray(chunkBytes)
                var consecutiveErrors = 0
                var consecutiveZeroReads = 0
                var consecutiveZeroChunks = 0
                var lastPartialCandidate = ""
                var partialHits = 0
                var lastLoggedHeard = ""
                var wakeTriggered = false
                var interruptedByError = false

                try {
                    while (running.get() && !stopRequested.get()) {
                        val read = session.record.read(buffer, 0, buffer.size)
                        if (read <= 0) {
                            if (read < 0 && running.get() && !stopRequested.get()) {
                                consecutiveErrors++
                                if (consecutiveErrors > 8) {
                                    DiagnosticLogger.log("Wake", "Mic read interrupted ($read)")
                                    interruptedByError = true
                                    break
                                }
                                runCatching { Thread.sleep((120L * consecutiveErrors).coerceAtMost(800L)) }
                                preferMicSource = !preferMicSource
                                val reopened = openMicWithFallback(minBuf, preferMicSource)
                                if (reopened != null) {
                                    val (newRec, src) = reopened
                                    val newNs = if (src == MediaRecorder.AudioSource.MIC) {
                                        createNoiseSuppressor(newRec.audioSessionId)
                                    } else null
                                    session.swapRecord(newRec, newNs)
                                    consecutiveErrors = 0
                                    lastPartialCandidate = ""
                                    partialHits = 0
                                }
                            } else if (read == 0 && running.get() && !stopRequested.get()) {
                                consecutiveZeroReads++
                                if (consecutiveZeroReads >= 40) {
                                    consecutiveZeroReads = 0
                                    preferMicSource = !preferMicSource
                                    val reopened = openMicWithFallback(minBuf, preferMicSource)
                                    if (reopened != null) {
                                        val (newRec, src) = reopened
                                        val newNs = if (src == MediaRecorder.AudioSource.MIC) {
                                            createNoiseSuppressor(newRec.audioSessionId)
                                        } else null
                                        session.swapRecord(newRec, newNs)
                                        lastPartialCandidate = ""
                                        partialHits = 0
                                    }
                                } else {
                                    runCatching { Thread.sleep(15) }
                                }
                            }
                            continue
                        }
                        consecutiveErrors = 0
                        consecutiveZeroReads = 0

                        if (isAllZeroSamples(buffer, read)) {
                            consecutiveZeroChunks++
                            if (consecutiveZeroChunks >= 45) {
                                consecutiveZeroChunks = 0
                                preferMicSource = !preferMicSource
                                val reopened = openMicWithFallback(minBuf, preferMicSource)
                                if (reopened != null) {
                                    val (newRec, src) = reopened
                                    val newNs = if (src == MediaRecorder.AudioSource.MIC) {
                                        createNoiseSuppressor(newRec.audioSessionId)
                                    } else null
                                    session.swapRecord(newRec, newNs)
                                    lastPartialCandidate = ""
                                    partialHits = 0
                                    DiagnosticLogger.log("Wake", "Switched mic source after silent stream")
                                }
                            }
                            continue
                        }
                        consecutiveZeroChunks = 0
                        appendRing(buffer, read)

                        val isFinal = session.acceptWaveForm(buffer, read)
                        val heardText = if (isFinal) {
                            extractFinalText(session.readResultJson(true))
                        } else {
                            extractPartialText(session.readResultJson(false))
                        }

                        if (isFinal && heardText.isNotBlank() && heardText != lastLoggedHeard) {
                            lastLoggedHeard = heardText
                            DiagnosticLogger.log("Wake", "Heard final: '$heardText'")
                        }

                        val activePhrases = wakePhrasesProvider().map { it.trim().lowercase() }.filter { it.isNotBlank() }
                        val match = WakePhraseMatcher.findMatchWithTrailing(heardText, activePhrases)
                        if (match != null) {
                            val isSingleWord = !match.rawMatched.contains(' ')
                            if (!isFinal && isSingleWord) {
                                if (match.normalizedPhrase == lastPartialCandidate) partialHits++ else {
                                    lastPartialCandidate = match.normalizedPhrase
                                    partialHits = 1
                                }
                                if (partialHits < 2) continue
                            }

                            val now = System.currentTimeMillis()
                            if (now - lastTriggerMs.get() < TRIGGER_DEBOUNCE_MS) continue

                            val recentSnapshot = snapshotRing()
                            val recentRms = maxOf(
                                computePeakFrameRms(recentSnapshot),
                                computePeakFrameRms(buffer, read)
                            )
                            val baseMinRms = sensitivityToMinRms(sensitivityProvider())
                            val effectiveMinRms = if (isFinal || !isSingleWord) {
                                (baseMinRms * 0.35f).coerceAtLeast(1.5f)
                            } else {
                                baseMinRms
                            }
                            if (recentRms >= effectiveMinRms) {
                                lastTriggerMs.set(now)
                                wakeTriggered = true
                                // Release AudioRecord BEFORE notifying controller so LiveVoiceSession gets the mic in <5ms.
                                session.releaseRecordOnly()
                                running.set(false)
                                _status.value = _status.value.copy(
                                    running = false,
                                    lastMatchedPhrase = match.normalizedPhrase,
                                    lastDetectedAtMs = now,
                                    statusText = "detected: ${match.normalizedPhrase}"
                                )
                                DiagnosticLogger.log(
                                    "Wake",
                                    "Matched '${match.normalizedPhrase}' from '$heardText' (final=$isFinal, rms=${recentRms.toInt()})"
                                )
                                onWakeDetected(match.normalizedPhrase, recentSnapshot, match.trailingCommand)
                                break
                            }
                        } else if (isFinal) {
                            lastPartialCandidate = ""
                            partialHits = 0
                        }

                        if (mode.yieldMs > 0L) {
                            runCatching { Thread.sleep(mode.yieldMs) }
                        }
                    }
                } finally {
                    val wasStopped = stopRequested.get()
                    synchronized(stateLock) {
                        if (activeSession === session) activeSession = null
                        if (worker === Thread.currentThread()) worker = null
                    }
                    session.releaseOnce()
                    running.set(false)
                    if (!wakeTriggered) {
                        _status.value = _status.value.copy(
                            running = false,
                            statusText = if (interruptedByError && !wasStopped) "mic interrupted (retrying)" else "standby"
                        )
                    }
                    if (interruptedByError && !wasStopped && !wakeTriggered) {
                        onUnexpectedStop?.invoke()
                    }
                }
            }, "CailinWakeWord").also { it.start() }

            return true
        }
    }

    @SuppressLint("MissingPermission")
    fun startLiveTest(
        phrasesToTest: List<String>,
        onHeard: (String) -> Unit,
        onMatch: (String) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        stop()
        synchronized(stateLock) {
            val clean = phrasesToTest.map { it.trim().lowercase() }.filter { it.isNotBlank() }
            if (clean.isEmpty()) {
                mainHandler.post { onError("no phrases to test") }
                return false
            }
            val model = VoskModelLoader.load(appContext) ?: run {
                mainHandler.post { onError("vosk model missing") }
                return false
            }
            val rec = runCatching {
                Recognizer(model, CailinConstants.MIC_SAMPLE_RATE.toFloat())
            }.getOrNull() ?: run {
                mainHandler.post { onError("recognizer init failed") }
                return false
            }
            val minBuf = AudioRecord.getMinBufferSize(
                CailinConstants.MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val opened = openMicWithFallback(minBuf, preferMicFirst = false) ?: run {
                runCatching { rec.close() }
                mainHandler.post { onError("microphone unavailable") }
                return false
            }
            val (record, usedMicSource) = opened
            val ns = if (usedMicSource == MediaRecorder.AudioSource.MIC) {
                createNoiseSuppressor(record.audioSessionId)
            } else {
                null
            }
            val session = VoskSession(record, rec, ns)
            stopRequested.set(false)
            activeSession = session
            running.set(true)
            _status.value = _status.value.copy(running = true, statusText = "testing wake word")

            worker = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val buf = ByteArray(1024)
                var lastHeardSent = ""
                try {
                    while (running.get() && !stopRequested.get()) {
                        val read = session.record.read(buf, 0, buf.size)
                        if (read <= 0) {
                            if (read < 0) break
                            continue
                        }
                        val isFinal = session.acceptWaveForm(buf, read)
                        val text = if (isFinal) {
                            extractFinalText(session.readResultJson(true))
                        } else {
                            extractPartialText(session.readResultJson(false))
                        }
                        if (text.isNotBlank() && text != lastHeardSent) {
                            lastHeardSent = text
                            mainHandler.post { onHeard(text) }
                            val match = WakePhraseMatcher.findMatch(text, clean)
                            if (match != null) {
                                val normalized = match.second
                                mainHandler.post { onMatch(normalized) }
                            }
                        }
                    }
                } finally {
                    synchronized(stateLock) {
                        if (activeSession === session) activeSession = null
                        if (worker === Thread.currentThread()) worker = null
                    }
                    session.releaseOnce()
                    running.set(false)
                    _status.value = _status.value.copy(running = false, statusText = "standby")
                }
            }, "CailinWakeTest").also { it.start() }
            return true
        }
    }

    private fun createNoiseSuppressor(sessionId: Int): NoiseSuppressor? {
        if (!NoiseSuppressor.isAvailable()) return null
        return runCatching {
            NoiseSuppressor.create(sessionId)?.apply { enabled = true }
        }.getOrNull()
    }

    private fun isAllZeroSamples(bytes: ByteArray, length: Int): Boolean {
        var i = 0
        while (i + 1 < length) {
            if (bytes[i].toInt() != 0 || bytes[i + 1].toInt() != 0) return false
            i += 8
        }
        return true
    }

    private fun sensitivityToMinRms(sensitivity: Float): Float {
        // Gentle gate so normal/quiet speech never gets dropped once Vosk already matched.
        // 1.0 -> 2f, 0.78 -> 7.5f, 0.30 -> 19.5f
        val clamped = sensitivity.coerceIn(0.30f, 1.0f)
        return 2f + (1.0f - clamped) * 25f
    }

    private fun computePeakFrameRms(bytes: ByteArray, limitLen: Int = bytes.size): Float {
        val len = minOf(bytes.size, limitLen)
        if (len < 320) return 0f
        var best = 0f
        val step = minOf(640, len - (len % 2))
        var start = maxOf(0, len - CailinConstants.MIC_SAMPLE_RATE * 2 * 3 / 2)
        while (start + step <= len) {
            var sumSq = 0.0
            var count = 0
            var i = start
            while (i + 1 < start + step) {
                val s = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort().toDouble()
                sumSq += s * s
                count++
                i += 2
            }
            val rms = if (count == 0) 0f else sqrt(sumSq / count).toFloat()
            if (rms > best) best = rms
            start += maxOf(160, step / 2)
        }
        return best
    }

    private fun resetRingBuffer() {
        synchronized(ringLock) {
            ringWritePos = 0
            ringFilled = 0
        }
    }

    private fun appendRing(src: ByteArray, length: Int) {
        synchronized(ringLock) {
            var offset = 0
            var remaining = length
            while (remaining > 0) {
                val space = ringBuffer.size - ringWritePos
                val chunk = minOf(remaining, space)
                System.arraycopy(src, offset, ringBuffer, ringWritePos, chunk)
                ringWritePos = (ringWritePos + chunk) % ringBuffer.size
                ringFilled = minOf(ringBuffer.size, ringFilled + chunk)
                offset += chunk
                remaining -= chunk
            }
        }
    }

    private fun snapshotRing(): ByteArray {
        synchronized(ringLock) {
            if (ringFilled == 0) return ByteArray(0)
            val out = ByteArray(ringFilled)
            val start = (ringWritePos - ringFilled + ringBuffer.size) % ringBuffer.size
            val firstPart = minOf(ringFilled, ringBuffer.size - start)
            System.arraycopy(ringBuffer, start, out, 0, firstPart)
            if (firstPart < ringFilled) {
                System.arraycopy(ringBuffer, 0, out, firstPart, ringFilled - firstPart)
            }
            return out
        }
    }

    @SuppressLint("MissingPermission")
    private fun openMicWithFallback(bufferSize: Int, preferMicFirst: Boolean): Pair<AudioRecord, Int>? {
        val sources = if (preferMicFirst) {
            listOf(MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_RECOGNITION)
        } else {
            listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        }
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
                    return candidate to source
                }
                runCatching { candidate.stop() }
                candidate.release()
            }
            if (attempt < 2) runCatching { Thread.sleep(80L) }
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

    private fun extractPartialText(json: String): String {
        if (json.isBlank()) return ""
        return runCatching {
            JsonParser.parseString(json).asJsonObject
                .get("partial")?.asString
                ?.trim()
                ?.lowercase()
                .orEmpty()
        }.getOrDefault("")
    }

    fun stop() {
        val threadToJoin: Thread?
        val sessionToRelease: VoskSession?

        synchronized(stateLock) {
            stopRequested.set(true)
            running.set(false)
            threadToJoin = worker
            worker = null
            sessionToRelease = activeSession
            activeSession = null
            sessionToRelease?.stopRecordingOnly()
        }

        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            runCatching { threadToJoin.join(1_500) }
        }
        sessionToRelease?.releaseOnce()
        _status.value = _status.value.copy(running = false, statusText = "standby")
    }

    fun isRunning(): Boolean = running.get() && worker?.isAlive == true

    private companion object {
        const val RING_BUFFER_BYTES = CailinConstants.MIC_SAMPLE_RATE * 2 * 5 / 2
        const val TRIGGER_DEBOUNCE_MS = 800L
    }
}
