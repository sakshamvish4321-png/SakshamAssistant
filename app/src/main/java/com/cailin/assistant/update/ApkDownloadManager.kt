package com.cailin.assistant.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import com.cailin.assistant.data.DiagnosticLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Secure resumable HTTPS APK downloader:
 * - Enforces HTTPS URLs
 * - Respects Wi-Fi-only preference
 * - Checks available storage before downloading
 * - Supports Pause / Resume via HTTP Range requests
 * - Verifies SHA-256 checksum & APK signing certificate before marking READY_TO_INSTALL
 */
class ApkDownloadManager(
    context: Context,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(UpdateDownloadState())
    val state: StateFlow<UpdateDownloadState> = _state.asStateFlow()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private var downloadJob: Job? = null
    private val pauseRequested = AtomicBoolean(false)
    private var activeManifest: UpdateManifest? = null

    fun getDownloadDirectory(): File {
        val dir = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "cailin_updates")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getVerifiedApkFile(manifest: UpdateManifest): File =
        File(getDownloadDirectory(), "cailin-v${manifest.latestVersionCode}.apk")

    fun getPartialApkFile(manifest: UpdateManifest): File =
        File(getDownloadDirectory(), "cailin-v${manifest.latestVersionCode}.apk.part")

    fun isOnWifi(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun hasSufficientStorage(expectedBytes: Long): Boolean {
        val dir = getDownloadDirectory()
        val stat = runCatching { StatFs(dir.absolutePath) }.getOrNull() ?: return true
        val available = stat.availableBytes
        val required = expectedBytes.coerceAtLeast(10L * 1024L * 1024L) + MIN_STORAGE_BUFFER_BYTES
        return available >= required
    }

    fun startOrResume(manifest: UpdateManifest, wifiOnly: Boolean) {
        if (!UpdateChecker.isHttpsUrl(manifest.apkUrl)) {
            _state.value = UpdateDownloadState(
                status = UpdateTransferStatus.FAILED,
                error = "Blocked non-HTTPS download URL."
            )
            return
        }
        if (manifest.sha256.isBlank()) {
            _state.value = UpdateDownloadState(
                status = UpdateTransferStatus.FAILED,
                error = "Release missing SHA-256 checksum; refusing unverified download."
            )
            return
        }
        if (wifiOnly && !isOnWifi()) {
            _state.value = UpdateDownloadState(
                status = UpdateTransferStatus.FAILED,
                error = "Wi-Fi Only download is enabled. Connect to Wi-Fi or disable the toggle."
            )
            return
        }
        if (!hasSufficientStorage(manifest.sizeBytes)) {
            _state.value = UpdateDownloadState(
                status = UpdateTransferStatus.FAILED,
                error = "Insufficient device storage to download and install update."
            )
            return
        }

        val finalFile = getVerifiedApkFile(manifest)
        if (finalFile.exists()) {
            val preCheck = ApkSecurityVerifier.verifyApkFile(appContext, finalFile, manifest)
            if (preCheck.ok) {
                _state.value = UpdateDownloadState(
                    status = UpdateTransferStatus.READY_TO_INSTALL,
                    progressPercent = 100,
                    downloadedBytes = finalFile.length(),
                    totalBytes = finalFile.length(),
                    downloadedFilePath = finalFile.absolutePath,
                    message = "Verified APK ready to install"
                )
                return
            } else {
                finalFile.delete()
            }
        }

        activeManifest = manifest
        pauseRequested.set(false)
        downloadJob?.cancel()

        downloadJob = scope.launch(Dispatchers.IO) {
            val partFile = getPartialApkFile(manifest)
            var existingBytes = if (partFile.exists()) partFile.length() else 0L

            _state.value = UpdateDownloadState(
                status = UpdateTransferStatus.DOWNLOADING,
                progressPercent = if (manifest.sizeBytes > 0L) {
                    ((existingBytes * 100L) / manifest.sizeBytes).toInt().coerceIn(0, 99)
                } else 0,
                downloadedBytes = existingBytes,
                totalBytes = manifest.sizeBytes,
                message = if (existingBytes > 0L) "Resuming download..." else "Connecting..."
            )

            runCatching {
                val reqBuilder = Request.Builder()
                    .url(manifest.apkUrl)
                    .header("User-Agent", "Cailin-Android-Updater")
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }

                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 416) {
                        throw IllegalStateException("Download failed (HTTP ${resp.code})")
                    }

                    val appendMode = resp.code == 206 && existingBytes > 0L
                    if (!appendMode && existingBytes > 0L) {
                        partFile.delete()
                        existingBytes = 0L
                    }

                    val body = resp.body ?: throw IllegalStateException("Empty download response")
                    val contentLen = body.contentLength().coerceAtLeast(0L)
                    val totalBytes = when {
                        appendMode && contentLen > 0L -> existingBytes + contentLen
                        manifest.sizeBytes > 0L -> manifest.sizeBytes
                        contentLen > 0L -> contentLen
                        else -> 0L
                    }

                    if (!hasSufficientStorage((totalBytes - existingBytes).coerceAtLeast(0L))) {
                        throw IllegalStateException("Insufficient storage space during download")
                    }

                    var downloaded = existingBytes
                    var lastEmitMs = 0L
                    val buf = ByteArray(16 * 1024)

                    body.byteStream().use { input ->
                        FileOutputStream(partFile, appendMode).use { output ->
                            while (isActive && !pauseRequested.get()) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 160L) {
                                    lastEmitMs = now
                                    val pct = if (totalBytes > 0L) {
                                        ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                    } else 0
                                    _state.value = UpdateDownloadState(
                                        status = UpdateTransferStatus.DOWNLOADING,
                                        progressPercent = pct,
                                        downloadedBytes = downloaded,
                                        totalBytes = totalBytes,
                                        message = "Downloading $pct%"
                                    )
                                }
                            }
                        }
                    }

                    if (pauseRequested.get()) {
                        val pct = if (totalBytes > 0L) {
                            ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                        } else 0
                        _state.value = UpdateDownloadState(
                            status = UpdateTransferStatus.PAUSED,
                            progressPercent = pct,
                            downloadedBytes = downloaded,
                            totalBytes = totalBytes,
                            message = "Download paused at $pct%"
                        )
                        return@launch
                    }

                    _state.value = UpdateDownloadState(
                        status = UpdateTransferStatus.VERIFYING,
                        progressPercent = 100,
                        downloadedBytes = partFile.length(),
                        totalBytes = totalBytes.coerceAtLeast(partFile.length()),
                        message = "Verifying SHA-256 & signing certificate..."
                    )

                    if (finalFile.exists()) finalFile.delete()
                    if (!partFile.renameTo(finalFile)) {
                        partFile.copyTo(finalFile, overwrite = true)
                        partFile.delete()
                    }

                    val verification = ApkSecurityVerifier.verifyApkFile(appContext, finalFile, manifest)
                    if (!verification.ok) {
                        finalFile.delete()
                        DiagnosticLogger.log("OTA", "Verification rejected APK: ${verification.errorReason}")
                        _state.value = UpdateDownloadState(
                            status = UpdateTransferStatus.FAILED,
                            error = verification.errorReason
                        )
                        return@launch
                    }

                    DiagnosticLogger.log("OTA", "APK verified cleanly (${manifest.latestVersionName})")
                    _state.value = UpdateDownloadState(
                        status = UpdateTransferStatus.READY_TO_INSTALL,
                        progressPercent = 100,
                        downloadedBytes = finalFile.length(),
                        totalBytes = finalFile.length(),
                        downloadedFilePath = finalFile.absolutePath,
                        message = "SHA-256 & signature verified"
                    )
                }
            }.onFailure { err ->
                if (!pauseRequested.get()) {
                    DiagnosticLogger.log("OTA", "Download error: ${err.message}")
                    _state.value = UpdateDownloadState(
                        status = UpdateTransferStatus.FAILED,
                        downloadedBytes = if (partFile.exists()) partFile.length() else 0L,
                        totalBytes = manifest.sizeBytes,
                        error = err.message ?: "Download interrupted"
                    )
                }
            }
        }
    }

    fun pauseDownload() {
        pauseRequested.set(true)
        downloadJob?.cancel()
        val cur = _state.value
        if (cur.status == UpdateTransferStatus.DOWNLOADING) {
            _state.value = cur.copy(
                status = UpdateTransferStatus.PAUSED,
                message = "Paused at ${cur.progressPercent}%"
            )
        }
    }

    fun cancelAndClearCache() {
        pauseRequested.set(true)
        downloadJob?.cancel()
        runCatching {
            getDownloadDirectory().listFiles()?.forEach { it.delete() }
        }
        _state.value = UpdateDownloadState()
    }

    fun updateTransferStatus(status: UpdateTransferStatus, message: String = "", error: String = "") {
        _state.value = _state.value.copy(status = status, message = message, error = error)
    }

    private companion object {
        const val MIN_STORAGE_BUFFER_BYTES = 32L * 1024L * 1024L
    }
}
