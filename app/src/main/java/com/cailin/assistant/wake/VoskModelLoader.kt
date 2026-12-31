package com.cailin.assistant.wake

import android.content.Context
import android.content.res.AssetManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.vosk.Model
import java.io.File
import java.io.IOException

/**
 * Unpacks assets/model-en-us into internal filesDir once (guarded by .unpacked_v1)
 * and loads/pre-warms the offline Vosk Model asynchronously without blocking UI startup.
 */
object VoskModelLoader {

    private const val ASSET_DIR = "model-en-us"
    private const val DEST_DIR_NAME = "vosk-model-en-us"
    private const val MARKER_FILE = ".unpacked_v1"

    @Volatile
    private var cachedModel: Model? = null

    private val loadLock = Any()

    fun preloadAsync(context: Context, scope: CoroutineScope) {
        if (cachedModel != null) return
        val appContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            load(appContext)
        }
    }

    fun isLoaded(): Boolean = cachedModel != null

    fun isReady(context: Context): Boolean {
        if (cachedModel != null) return true
        val destDir = File(context.applicationContext.filesDir, DEST_DIR_NAME)
        val marker = File(destDir, MARKER_FILE)
        return marker.exists() || runCatching {
            context.applicationContext.assets.list(ASSET_DIR)?.isNotEmpty() == true
        }.getOrDefault(false)
    }

    fun load(context: Context): Model? {
        cachedModel?.let { return it }
        synchronized(loadLock) {
            cachedModel?.let { return it }
            val appContext = context.applicationContext
            val destDir = File(appContext.filesDir, DEST_DIR_NAME)
            val marker = File(destDir, MARKER_FILE)

            val firstAttempt = runCatching {
                if (!marker.exists()) {
                    if (destDir.exists()) destDir.deleteRecursively()
                    copyAssetDir(appContext.assets, ASSET_DIR, destDir)
                    marker.createNewFile()
                }
                Model(destDir.absolutePath).also { cachedModel = it }
            }.getOrNull()
            if (firstAttempt != null) return firstAttempt

            // Self-heal corrupted or partially extracted model directories on retry.
            return runCatching {
                if (destDir.exists()) destDir.deleteRecursively()
                copyAssetDir(appContext.assets, ASSET_DIR, destDir)
                marker.createNewFile()
                Model(destDir.absolutePath).also { cachedModel = it }
            }.getOrNull()
        }
    }

    @Throws(IOException::class)
    private fun copyAssetDir(assets: AssetManager, assetPath: String, destDir: File) {
        val entries = assets.list(assetPath) ?: return
        if (entries.isEmpty()) {
            destDir.parentFile?.mkdirs()
            assets.open(assetPath).use { input ->
                destDir.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            return
        }
        destDir.mkdirs()
        for (entry in entries) {
            copyAssetDir(assets, "$assetPath/$entry", File(destDir, entry))
        }
    }
}
