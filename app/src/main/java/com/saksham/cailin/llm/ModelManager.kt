package com.saksham.cailin.llm

import android.content.Context
import android.net.Uri
import com.saksham.cailin.data.SakshamConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

sealed class ModelInstallState {
    data object NotInstalled : ModelInstallState()
    data class Downloading(
        val bytesRead: Long,
        val totalBytes: Long,
        val speedBytesPerSec: Long
    ) : ModelInstallState() {
        val progress: Float
            get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    }
    data object Verifying : ModelInstallState()
    data class Installed(val file: File, val sizeBytes: Long) : ModelInstallState()
    data class Error(val message: String) : ModelInstallState()
}

/**
 * Manages app-private GGUF storage, consent-only downloads, local file import,
 * and GGUF header verification. Never downloads automatically without user action.
 */
class ModelManager(
    context: Context,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val modelsDir = File(appContext.filesDir, "models").apply { mkdirs() }
    private val activeModelFile = File(modelsDir, SakshamConstants.LOCAL_MODEL_FILENAME)
    private val partFile = File(modelsDir, "${SakshamConstants.LOCAL_MODEL_FILENAME}.part")

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _installState = MutableStateFlow<ModelInstallState>(ModelInstallState.NotInstalled)
    val installState: StateFlow<ModelInstallState> = _installState.asStateFlow()

    private var downloadJob: Job? = null

    init {
        refreshInstalledModel()
    }

    fun getModelsDir(): File = modelsDir

    fun getModelFile(): File? = findInstalledModel()

    fun isModelInstalled(): Boolean = findInstalledModel() != null

    fun refreshInstalledModel(): File? {
        if (downloadJob?.isActive == true) return null
        val found = findInstalledModel()
        _installState.value = if (found != null) {
            ModelInstallState.Installed(found, found.length())
        } else {
            ModelInstallState.NotInstalled
        }
        return found
    }

    private fun findInstalledModel(): File? {
        if (GgufValidator.isValidModelFile(activeModelFile, SakshamConstants.LOCAL_MODEL_MIN_BYTES)) {
            return activeModelFile
        }
        val anyValid = modelsDir.listFiles()
            ?.firstOrNull { it.extension.equals("gguf", ignoreCase = true) && GgufValidator.isValidModelFile(it) }
        return anyValid
    }

    /**
     * Starts model download strictly after explicit user action/consent.
     */
    fun startDownloadWithUserConsent(url: String = SakshamConstants.LOCAL_MODEL_URL) {
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch(Dispatchers.IO) {
            try {
                modelsDir.mkdirs()
                val request = Request.Builder().url(url).build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        _installState.value = ModelInstallState.Error("download failed (http ${response.code})")
                        return@launch
                    }
                    val body = response.body ?: run {
                        _installState.value = ModelInstallState.Error("empty download body")
                        return@launch
                    }
                    val total = body.contentLength().takeIf { it > 0L }
                        ?: SakshamConstants.LOCAL_MODEL_EXPECTED_BYTES

                    var downloaded = 0L
                    var lastReportMs = System.currentTimeMillis()
                    var lastReportBytes = 0L
                    var speedBps = 0L
                    _installState.value = ModelInstallState.Downloading(0L, total, 0L)

                    body.byteStream().use { input ->
                        FileOutputStream(partFile, false).use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (isActive) {
                                val read = input.read(buf)
                                if (read < 0) break
                                output.write(buf, 0, read)
                                downloaded += read

                                val now = System.currentTimeMillis()
                                val elapsed = now - lastReportMs
                                if (elapsed >= 250L) {
                                    val delta = downloaded - lastReportBytes
                                    speedBps = (delta * 1000L) / elapsed.coerceAtLeast(1L)
                                    lastReportMs = now
                                    lastReportBytes = downloaded
                                    _installState.value = ModelInstallState.Downloading(downloaded, total, speedBps)
                                }
                            }
                            output.flush()
                        }
                    }

                    if (!isActive) {
                        partFile.delete()
                        refreshInstalledModel()
                        return@launch
                    }

                    _installState.value = ModelInstallState.Verifying
                    if (!GgufValidator.isValidModelFile(partFile, SakshamConstants.LOCAL_MODEL_MIN_BYTES)) {
                        partFile.delete()
                        _installState.value = ModelInstallState.Error("downloaded file failed gguf verification")
                        return@launch
                    }

                    if (activeModelFile.exists()) activeModelFile.delete()
                    if (!partFile.renameTo(activeModelFile)) {
                        partFile.copyTo(activeModelFile, overwrite = true)
                        partFile.delete()
                    }
                    _installState.value = ModelInstallState.Installed(activeModelFile, activeModelFile.length())
                }
            } catch (_: CancellationException) {
                partFile.delete()
                refreshInstalledModel()
            } catch (t: Throwable) {
                partFile.delete()
                _installState.value = ModelInstallState.Error(t.message ?: "download error")
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        partFile.delete()
        refreshInstalledModel()
    }

    /**
     * Imports a user-selected GGUF model into app-private storage.
     */
    suspend fun importLocalModel(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            _installState.value = ModelInstallState.Verifying
            modelsDir.mkdirs()
            val importTmp = File(modelsDir, "import.tmp.part")
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(importTmp, false).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        output.write(buf, 0, read)
                    }
                    output.flush()
                }
            } ?: run {
                refreshInstalledModel()
                _installState.value = ModelInstallState.Error("unable to read selected file")
                return@withContext false
            }

            if (!GgufValidator.isValidModelFile(importTmp)) {
                importTmp.delete()
                _installState.value = ModelInstallState.Error("invalid gguf file")
                return@withContext false
            }

            if (activeModelFile.exists()) activeModelFile.delete()
            if (!importTmp.renameTo(activeModelFile)) {
                importTmp.copyTo(activeModelFile, overwrite = true)
                importTmp.delete()
            }
            _installState.value = ModelInstallState.Installed(activeModelFile, activeModelFile.length())
            true
        } catch (t: Throwable) {
            _installState.value = ModelInstallState.Error(t.message ?: "import failed")
            false
        }
    }

    fun deleteInstalledModels() {
        cancelDownload()
        modelsDir.listFiles()?.forEach { it.delete() }
        _installState.value = ModelInstallState.NotInstalled
    }
}
