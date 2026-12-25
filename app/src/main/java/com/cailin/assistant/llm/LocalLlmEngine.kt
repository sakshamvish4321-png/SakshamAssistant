package com.cailin.assistant.llm

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

enum class LocalModelLoadState {
    NOT_LOADED,
    LOADING,
    LOADED,
    ERROR
}

/**
 * Thread-safe Kotlin bridge to native llama.cpp (arm64-v8a optimized).
 * Runs all model loading and token generation on a single-threaded background dispatcher
 * so UI never freezes and memory usage remains bounded.
 */
class LocalLlmEngine(context: Context) {

    private val appContext = context.applicationContext

    @OptIn(ExperimentalCoroutinesApi::class)
    private val inferenceDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val opMutex = Mutex()

    private val _loadState = MutableStateFlow(LocalModelLoadState.NOT_LOADED)
    val loadState: StateFlow<LocalModelLoadState> = _loadState.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _runtimeInfo = MutableStateFlow("")
    val runtimeInfo: StateFlow<String> = _runtimeInfo.asStateFlow()

    @Volatile
    private var nativeReady = false

    @Volatile
    private var loadedModelPath: String? = null

    @Volatile
    private var lastSystemPrompt: String = ""

    fun interface TokenCallback {
        fun onToken(token: String)
    }

    private external fun nativeInit(nativeLibDir: String)
    private external fun nativeLoadModel(modelPath: String, nCtx: Int, nThreads: Int): Int
    private external fun nativeResetChat(systemPrompt: String): Int
    private external fun nativeGenerateReply(userMessage: String, maxTokens: Int, callback: TokenCallback): Int
    private external fun nativeCancelGeneration()
    private external fun nativeUnloadModel()
    private external fun nativeIsLoaded(): Boolean
    private external fun nativeModelSizeBytes(): Long
    private external fun nativeRuntimeInfo(): String

    private fun ensureNativeInitialized(): Boolean {
        if (nativeReady) return true
        if (!isSupportedAbi()) {
            _lastError.value = "unsupported cpu abi (${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"})"
            return false
        }
        return runCatching {
            System.loadLibrary("cailin_llama")
            val libDir = appContext.applicationInfo.nativeLibraryDir.orEmpty()
            nativeInit(libDir)
            nativeReady = true
            _runtimeInfo.value = runCatching { nativeRuntimeInfo() }.getOrDefault("")
            true
        }.getOrElse { err ->
            _lastError.value = err.message ?: "native llama init failed"
            _loadState.value = LocalModelLoadState.ERROR
            false
        }
    }

    suspend fun loadModel(
        modelFile: File,
        systemPrompt: String,
        contextSize: Int,
        threadCount: Int
    ): Boolean = withContext(inferenceDispatcher) {
        opMutex.withLock {
            if (!modelFile.exists() || !modelFile.canRead()) {
                _loadState.value = LocalModelLoadState.NOT_LOADED
                _lastError.value = "model file not found"
                return@withLock false
            }
            if (!ensureNativeInitialized()) {
                return@withLock false
            }
            if (_loadState.value == LocalModelLoadState.LOADED &&
                loadedModelPath == modelFile.absolutePath &&
                nativeIsLoaded()
            ) {
                return@withLock true
            }

            _loadState.value = LocalModelLoadState.LOADING
            _lastError.value = null

            val rc = nativeLoadModel(modelFile.absolutePath, contextSize, threadCount)
            if (rc != 0) {
                loadedModelPath = null
                _loadState.value = LocalModelLoadState.ERROR
                _lastError.value = "model load failed (code $rc)"
                return@withLock false
            }

            val promptRc = nativeResetChat(systemPrompt)
            if (promptRc != 0) {
                nativeUnloadModel()
                loadedModelPath = null
                _loadState.value = LocalModelLoadState.ERROR
                _lastError.value = "system prompt init failed ($promptRc)"
                return@withLock false
            }

            loadedModelPath = modelFile.absolutePath
            lastSystemPrompt = systemPrompt
            _runtimeInfo.value = runCatching { nativeRuntimeInfo() }.getOrDefault("")
            _loadState.value = LocalModelLoadState.LOADED
            true
        }
    }

    suspend fun resetConversation(systemPrompt: String): Boolean = withContext(inferenceDispatcher) {
        opMutex.withLock {
            if (!nativeReady || !nativeIsLoaded()) return@withLock false
            lastSystemPrompt = systemPrompt
            nativeResetChat(systemPrompt) == 0
        }
    }

    /**
     * Streams generated tokens on the single-threaded inference dispatcher.
     * Returns the full assembled assistant text (or partial text if cancelled).
     */
    suspend fun generateReply(
        userMessage: String,
        maxTokens: Int = 220,
        onToken: (String) -> Unit
    ): Result<String> = withContext(inferenceDispatcher) {
        opMutex.withLock {
            if (!nativeReady || !nativeIsLoaded()) {
                return@withLock Result.failure(IllegalStateException("local model not loaded"))
            }
            val clean = userMessage.trim()
            if (clean.isEmpty()) {
                return@withLock Result.failure(IllegalArgumentException("empty prompt"))
            }

            val sb = StringBuilder()
            try {
                val rc = nativeGenerateReply(clean, maxTokens) { piece ->
                    sb.append(piece)
                    onToken(piece)
                }
                if (rc == 0 || rc == 4) {
                    Result.success(sb.toString().trim())
                } else {
                    Result.failure(IllegalStateException("generation error ($rc)"))
                }
            } catch (e: CancellationException) {
                nativeCancelGeneration()
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }
    }

    fun cancelGeneration() {
        if (nativeReady) {
            runCatching { nativeCancelGeneration() }
        }
    }

    suspend fun unload() = withContext(inferenceDispatcher) {
        cancelGeneration()
        opMutex.withLock {
            if (nativeReady) {
                runCatching { nativeUnloadModel() }
            }
            loadedModelPath = null
            _loadState.value = LocalModelLoadState.NOT_LOADED
        }
    }

    fun isLoaded(): Boolean = nativeReady && runCatching { nativeIsLoaded() }.getOrDefault(false)

    fun getLoadedModelSizeMb(): Long {
        if (!isLoaded()) return 0L
        return runCatching { nativeModelSizeBytes() / (1024L * 1024L) }.getOrDefault(0L)
    }

    private fun isSupportedAbi(): Boolean {
        val abis = Build.SUPPORTED_ABIS
        return abis.any { it == "arm64-v8a" || it == "x86_64" }
    }
}
