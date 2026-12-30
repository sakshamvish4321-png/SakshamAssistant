package com.cailin.assistant.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.engine.CailinHttpClients
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Secure resumable HTTPS APK downloader:
 * - Enforces HTTPS URLs
 * - Supports both public GitHub downloads and authenticated GitHub API asset downloads
 * - Respects Wi-Fi-only preference
 * - Checks available storage before downloading
 * - Supports Pause / Resume via HTTP Range requests without CancellationException races
 * - Verifies SHA-256 checksum & APK signing certificate before marking READY_TO_INSTALL
 */
class ApkDownloadManager(
    context: Context,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(UpdateDownloadState())
    val state: StateFlow<UpdateDownloadState> = _state.asStateFlow()

    private val client
        get() = CailinHttpClients.otaDownload

    private var downloadJob: Job? = null
    private val pauseRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    fun getDownloadDirectory(): File {
        val dir = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "cailin_updates")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getVerifiedApkFile(manifest: UpdateManifest): File {
        val tag = manifest.sha256.trim().lowercase().take(8)
        val suffix = if (tag.isNotBlank()) "-$tag" else ""
        return File(getDownloadDirectory(), "cailin-v${manifest.latestVersionCode}$suffix.apk")
    }

    fun getPartialApkFile(manifest: UpdateManifest): File {
        val tag = manifest.sha256.trim().lowercase().take(8)
        val suffix = if (tag.isNotBlank()) "-$tag" else ""
        return File(getDownloadDirectory(), "cailin-v${manifest.latestVersionCode}$suffix.apk.part")
    }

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

    fun inspectCachedApk(manifest: UpdateManifest): Boolean {
        val finalFile = getVerifiedApkFile(manifest)
        if (!finalFile.exists()) return false
        val check = ApkSecurityVerifier.verifyApkFile(appContext, finalFile, manifest)
        return if (check.ok) {
            _state.value = UpdateDownloadState(
                status = UpdateTransferStatus.READY_TO_INSTALL,
                progressPercent = 100,
                downloadedBytes = finalFile.length(),
                totalBytes = finalFile.length(),
                downloadedFilePath = finalFile.absolutePath,
                message = "Verified APK ready to install"
            )
            true
        } else {
            finalFile.delete()
            false
        }
    }

    fun cleanupCache() {
        runCatching {
            getDownloadDirectory().listFiles()?.forEach { it.delete() }
        }
        val cur = _state.value
        if (cur.status == UpdateTransferStatus.READY_TO_INSTALL ||
            cur.status == UpdateTransferStatus.PAUSED ||
            cur.status == UpdateTransferStatus.FAILED
        ) {
            _state.value = UpdateDownloadState()
        }
    }

    fun startOrResume(manifest: UpdateManifest, wifiOnly: Boolean, githubToken: String = "") {
        val cleanToken = githubToken.trim()
        val useApiAsset = cleanToken.isNotBlank() &&
            UpdateChecker.isHttpsUrl(manifest.apkAssetApiUrl)
        val downloadUrl = if (useApiAsset) manifest.apkAssetApiUrl else manifest.apkUrl

        if (!UpdateChecker.isHttpsUrl(downloadUrl)) {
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

        if (inspectCachedApk(manifest)) return

        pauseRequested.set(false)
        cancelRequested.set(false)
        downloadJob?.cancel()

        downloadJob = scope.launch(Dispatchers.IO) {
            val finalFile = getVerifiedApkFile(manifest)
            val partFile = getPartialApkFile(manifest)
            // Remove stale cached/partial APKs from earlier builds or different checksums.
            runCatching {
                getDownloadDirectory().listFiles()?.forEach { file ->
                    if (file.name != finalFile.name && file.name != partFile.name) {
                        file.delete()
                    }
                }
            }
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

            try {
                fun buildRequest(rangeStartBytes: Long): Request {
                    val reqBuilder = Request.Builder()
                        .url(downloadUrl)
                        .header("User-Agent", "Cailin-Android-Updater")
                    if (useApiAsset) {
                        reqBuilder.header("Accept", "application/octet-stream")
                        reqBuilder.header("Authorization", "Bearer $cleanToken")
                    } else if (cleanToken.isNotBlank() &&
                        (downloadUrl.contains("github.com") || downloadUrl.contains("githubusercontent.com"))
                    ) {
                        reqBuilder.header("Authorization", "Bearer $cleanToken")
                    }
                    if (rangeStartBytes > 0L) {
                        reqBuilder.header("Range", "bytes=$rangeStartBytes-")
                    }
                    return reqBuilder.build()
                }

                var response = client.newCall(buildRequest(existingBytes)).execute()
                if (response.code == 416 && existingBytes > 0L) {
                    response.close()
                    partFile.delete()
                    existingBytes = 0L
                    response = client.newCall(buildRequest(0L)).execute()
                }

                response.use { resp ->
                    if (!resp.isSuccessful) {
                        val hint = when (resp.code) {
                            404 -> "Download failed (HTTP 404). Private repos require a GitHub Token in Update Settings."
                            401, 403 -> "Download unauthorized (HTTP ${resp.code}). Verify GitHub Token permissions."
                            else -> "Download failed (HTTP ${resp.code})"
                        }
                        throw IllegalStateException(hint)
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
                            while (isActive && !pauseRequested.get() && !cancelRequested.get()) {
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

                    if (cancelRequested.get()) {
                        partFile.delete()
                        _state.value = UpdateDownloadState()
                        return@launch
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
                        partFile.delete()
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
            } catch (ce: CancellationException) {
                if (cancelRequested.get()) {
                    partFile.delete()
                    _state.value = UpdateDownloadState()
                } else if (pauseRequested.get()) {
                    val curBytes = if (partFile.exists()) partFile.length() else existingBytes
                    val pct = if (manifest.sizeBytes > 0L) {
                        ((curBytes * 100L) / manifest.sizeBytes).toInt().coerceIn(0, 99)
                    } else _state.value.progressPercent
                    _state.value = UpdateDownloadState(
                        status = UpdateTransferStatus.PAUSED,
                        progressPercent = pct,
                        downloadedBytes = curBytes,
                        totalBytes = manifest.sizeBytes,
                        message = "Download paused at $pct%"
                    )
                }
                throw ce
            } catch (err: Throwable) {
                if (!pauseRequested.get() && !cancelRequested.get()) {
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
        cancelRequested.set(true)
        pauseRequested.set(true)
        val job = downloadJob
        downloadJob = null
        scope.launch(Dispatchers.IO) {
            job?.cancel()
            runCatching { job?.join() }
            cleanupCache()
            _state.value = UpdateDownloadState()
        }
    }

    fun updateTransferStatus(status: UpdateTransferStatus, message: String = "", error: String = "") {
        _state.value = _state.value.copy(status = status, message = message, error = error)
    }

    private companion object {
        const val MIN_STORAGE_BUFFER_BYTES = 32L * 1024L * 1024L
    }
}
