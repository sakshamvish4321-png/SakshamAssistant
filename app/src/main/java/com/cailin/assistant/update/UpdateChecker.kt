package com.cailin.assistant.update

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class UpdateCheckOutcome(
    val ok: Boolean,
    val updateAvailable: Boolean = false,
    val mandatory: Boolean = false,
    val manifest: UpdateManifest? = null,
    val skippedReason: String = "",
    val error: String = ""
)

/**
 * Checks GitHub Releases API or a configurable HTTPS JSON manifest server.
 * Strictly enforces HTTPS URLs and throttles automatic checks.
 */
object UpdateChecker {

    const val DEFAULT_GITHUB_RELEASES_API =
        "https://api.github.com/repos/sakshamvish4321-png/SakshamAssistant/releases/latest"

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val gson = Gson()

    fun shouldRunAutoCheck(settings: UpdateSettings, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!settings.autoCheckEnabled) return false
        val intervalMs = settings.checkIntervalHours.coerceAtLeast(1) * 3_600_000L
        return nowMs - settings.lastCheckedAtMs >= intervalMs
    }

    fun isHttpsUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("https://", ignoreCase = true)
    }

    fun checkForUpdate(
        installedVersionCode: Long,
        settings: UpdateSettings,
        forceManual: Boolean
    ): UpdateCheckOutcome {
        val now = System.currentTimeMillis()
        if (!forceManual && !shouldRunAutoCheck(settings, now)) {
            return UpdateCheckOutcome(
                ok = true,
                skippedReason = "Checked recently; throttling automatic check."
            )
        }

        val targetUrl = when (settings.sourceType) {
            UpdateSourceType.GITHUB_RELEASES -> DEFAULT_GITHUB_RELEASES_API
            UpdateSourceType.CUSTOM_HTTPS_MANIFEST -> settings.customManifestUrl.trim()
        }

        if (!isHttpsUrl(targetUrl)) {
            return UpdateCheckOutcome(
                ok = false,
                error = "Update server URL must use HTTPS."
            )
        }

        val manifest = runCatching {
            when (settings.sourceType) {
                UpdateSourceType.GITHUB_RELEASES -> fetchFromGitHubRelease(targetUrl)
                UpdateSourceType.CUSTOM_HTTPS_MANIFEST -> fetchJsonManifest(targetUrl)
            }
        }.getOrElse { err ->
            return UpdateCheckOutcome(
                ok = false,
                error = err.message ?: "Network error checking for updates."
            )
        }

        if (manifest == null) {
            return UpdateCheckOutcome(
                ok = false,
                error = "No valid APK update manifest found."
            )
        }

        if (!isHttpsUrl(manifest.apkUrl)) {
            return UpdateCheckOutcome(
                ok = false,
                error = "Manifest APK download URL must use HTTPS."
            )
        }

        val available = VersionManager.isUpdateAvailable(installedVersionCode, manifest)
        val belowMin = VersionManager.isBelowMinimumSupported(installedVersionCode, manifest)
        return UpdateCheckOutcome(
            ok = true,
            updateAvailable = available,
            mandatory = manifest.mandatory || belowMin,
            manifest = manifest
        )
    }

    private fun fetchJsonManifest(url: String): UpdateManifest? {
        val body = httpGetString(url) ?: return null
        return parseManifestJson(body, url)
    }

    private fun fetchFromGitHubRelease(apiUrl: String): UpdateManifest? {
        val body = httpGetString(apiUrl) ?: return null
        val root = JsonParser.parseString(body).asJsonObject
        val assets = root.getAsJsonArray("assets") ?: JsonArray()

        // Prefer dedicated update-manifest.json attached to the GitHub Release.
        var manifestAssetUrl = ""
        var apkUrl = ""
        var apkSize = 0L
        var shaAssetUrl = ""

        for (elem in assets) {
            val obj = elem.asJsonObject
            val name = obj.get("name")?.asString.orEmpty()
            val dlUrl = obj.get("browser_download_url")?.asString.orEmpty()
            if (!isHttpsUrl(dlUrl)) continue
            when {
                name.equals("update-manifest.json", ignoreCase = true) -> manifestAssetUrl = dlUrl
                name.endsWith(".apk", ignoreCase = true) -> {
                    apkUrl = dlUrl
                    apkSize = obj.get("size")?.asLong ?: 0L
                }
                name.endsWith(".sha256", ignoreCase = true) -> shaAssetUrl = dlUrl
            }
        }

        if (manifestAssetUrl.isNotBlank()) {
            fetchJsonManifest(manifestAssetUrl)?.let { return it }
        }
        if (apkUrl.isBlank()) return null

        val shaHex = if (shaAssetUrl.isNotBlank()) {
            httpGetString(shaAssetUrl)?.trim()?.split(Regex("\\s+"))?.firstOrNull().orEmpty()
        } else {
            ""
        }

        val tagName = root.get("tag_name")?.asString.orEmpty().trim()
        val releaseNotes = root.get("body")?.asString.orEmpty().trim()
        val publishedAt = root.get("published_at")?.asString.orEmpty().take(10)
        val parsedCode = extractVersionCodeFromText(releaseNotes)
            ?: inferVersionCodeFromTag(tagName)

        return UpdateManifest(
            latestVersionName = tagName.removePrefix("v").ifBlank { "unknown" },
            latestVersionCode = parsedCode,
            minSupportedVersionCode = 1L,
            apkUrl = apkUrl,
            sha256 = shaHex,
            sizeBytes = apkSize,
            releaseNotes = releaseNotes,
            newFeatures = parseBulletSection(releaseNotes, listOf("feature", "added", "new")),
            bugFixes = parseBulletSection(releaseNotes, listOf("fix", "bug")),
            releaseDate = publishedAt,
            mandatory = releaseNotes.contains("[mandatory]", ignoreCase = true),
            sourceUrl = apiUrl
        )
    }

    fun parseManifestJson(json: String, sourceUrl: String = ""): UpdateManifest? {
        return runCatching {
            val obj = JsonParser.parseString(json).asJsonObject
            val versionName = obj.str("latestVersionName").ifBlank { obj.str("versionName") }
            val versionCode = obj.longVal("latestVersionCode").takeIf { it > 0L }
                ?: obj.longVal("versionCode")
            val apkUrl = obj.str("apkUrl").ifBlank { obj.str("downloadUrl") }
            val sha256 = obj.str("sha256").ifBlank { obj.str("apkSha256") }
            if (versionName.isBlank() || versionCode <= 0L || apkUrl.isBlank()) return null

            UpdateManifest(
                latestVersionName = versionName,
                latestVersionCode = versionCode,
                minSupportedVersionCode = obj.longVal("minSupportedVersionCode").coerceAtLeast(1L),
                apkUrl = apkUrl,
                sha256 = sha256,
                expectedCertSha256 = obj.str("expectedCertSha256"),
                sizeBytes = obj.longVal("sizeBytes"),
                releaseNotes = obj.str("releaseNotes"),
                newFeatures = obj.strList("newFeatures"),
                bugFixes = obj.strList("bugFixes"),
                releaseDate = obj.str("releaseDate"),
                mandatory = obj.boolVal("mandatory"),
                sourceUrl = sourceUrl
            )
        }.getOrNull()
    }

    private fun httpGetString(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json, application/json, text/plain")
            .header("User-Agent", "Cailin-Android-Updater")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} from update server")
            }
            return resp.body?.string()
        }
    }

    private fun extractVersionCodeFromText(text: String): Long? {
        val m = Regex("(?i)versionCode\\s*[:=]\\s*(\\d+)").find(text)
        return m?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    private fun inferVersionCodeFromTag(tag: String): Long {
        val parts = tag.removePrefix("v").split('.').map { it.toLongOrNull() ?: 0L }
        if (parts.isEmpty()) return 0L
        val major = parts.getOrElse(0) { 0L }
        val minor = parts.getOrElse(1) { 0L }
        val patch = parts.getOrElse(2) { 0L }
        return major * 10000L + minor * 100L + patch
    }

    private fun parseBulletSection(notes: String, keywords: List<String>): List<String> {
        return notes.lines()
            .map { it.trim() }
            .filter { line ->
                (line.startsWith("-") || line.startsWith("*")) &&
                    keywords.any { kw -> line.contains(kw, ignoreCase = true) }
            }
            .map { it.trimStart('-', '*', ' ').trim() }
            .take(8)
    }

    private fun JsonObject.str(key: String): String =
        runCatching { if (has(key) && !get(key).isJsonNull) get(key).asString else "" }.getOrDefault("")

    private fun JsonObject.longVal(key: String): Long =
        runCatching { if (has(key) && !get(key).isJsonNull) get(key).asLong else 0L }.getOrDefault(0L)

    private fun JsonObject.boolVal(key: String): Boolean =
        runCatching { if (has(key) && !get(key).isJsonNull) get(key).asBoolean else false }.getOrDefault(false)

    private fun JsonObject.strList(key: String): List<String> =
        runCatching {
            if (has(key) && get(key).isJsonArray) {
                getAsJsonArray(key).mapNotNull { el ->
                    runCatching { el.asString.trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
                }
            } else {
                emptyList()
            }
        }.getOrDefault(emptyList())
}
