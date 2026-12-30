package com.cailin.assistant.update

import com.cailin.assistant.engine.CailinHttpClients
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.Request

data class UpdateCheckOutcome(
    val ok: Boolean,
    val updateAvailable: Boolean = false,
    val mandatory: Boolean = false,
    val manifest: UpdateManifest? = null,
    val skippedReason: String = "",
    val error: String = ""
)

/**
 * Checks GitHub Releases API (public or private with optional PAT) or a configurable
 * HTTPS JSON manifest server. Strictly enforces HTTPS URLs and throttles automatic checks.
 */
object UpdateChecker {

    const val DEFAULT_GITHUB_REPO = "sakshamvish4321-png/SakshamAssistant"
    const val DEFAULT_GITHUB_RELEASES_API =
        "https://api.github.com/repos/$DEFAULT_GITHUB_REPO/releases/latest"

    private val client
        get() = CailinHttpClients.otaCheck

    fun buildGithubReleasesApiUrl(repo: String): String {
        val clean = repo.trim().removePrefix("https://github.com/").trim('/')
            .ifBlank { DEFAULT_GITHUB_REPO }
        return "https://api.github.com/repos/$clean/releases/latest"
    }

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
        forceManual: Boolean,
        githubToken: String = ""
    ): UpdateCheckOutcome {
        val now = System.currentTimeMillis()
        if (!forceManual && !shouldRunAutoCheck(settings, now)) {
            return UpdateCheckOutcome(
                ok = true,
                skippedReason = "Checked recently; throttling automatic check."
            )
        }

        val targetUrl = when (settings.sourceType) {
            UpdateSourceType.GITHUB_RELEASES -> buildGithubReleasesApiUrl(settings.githubRepo)
            UpdateSourceType.CUSTOM_HTTPS_MANIFEST -> settings.customManifestUrl.trim()
        }

        if (!isHttpsUrl(targetUrl)) {
            return UpdateCheckOutcome(
                ok = false,
                error = "Update server URL must use HTTPS."
            )
        }

        val cleanToken = githubToken.trim()
        val manifest = runCatching {
            when (settings.sourceType) {
                UpdateSourceType.GITHUB_RELEASES -> fetchFromGitHubRelease(targetUrl, cleanToken)
                UpdateSourceType.CUSTOM_HTTPS_MANIFEST -> fetchJsonManifest(targetUrl, cleanToken)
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
                error = "No valid APK release found in this repository."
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

    private fun fetchJsonManifest(
        url: String,
        token: String = "",
        acceptOctetStream: Boolean = false
    ): UpdateManifest? {
        val body = httpGetString(url, token, acceptOctetStream) ?: return null
        return parseManifestJson(body, url)
    }

    internal fun parseGitHubReleaseJson(
        body: String,
        apiUrl: String,
        fetchAssetText: (assetUrl: String, isApiAsset: Boolean) -> String? = { _, _ -> null },
        preferApiAssets: Boolean = false
    ): UpdateManifest? {
        val root = JsonParser.parseString(body).asJsonObject
        val assets = root.getAsJsonArray("assets") ?: JsonArray()

        var manifestBrowserUrl = ""
        var manifestApiUrl = ""
        var apkBrowserUrl = ""
        var apkApiUrl = ""
        var apkSize = 0L
        var apkDigestSha = ""
        var shaBrowserUrl = ""
        var shaApiUrl = ""

        for (elem in assets) {
            val obj = elem.asJsonObject
            val name = obj.get("name")?.asString.orEmpty()
            val dlUrl = obj.get("browser_download_url")?.asString.orEmpty()
            val assetApi = obj.get("url")?.asString.orEmpty()
            val digestRaw = if (obj.has("digest") && !obj.get("digest").isJsonNull) {
                obj.get("digest").asString.orEmpty()
            } else ""
            val shaFromDigest = digestRaw.removePrefix("sha256:").trim()
                .takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' } }
                .orEmpty()

            if (!isHttpsUrl(dlUrl) && !isHttpsUrl(assetApi)) continue
            when {
                name.equals("update-manifest.json", ignoreCase = true) -> {
                    manifestBrowserUrl = dlUrl
                    manifestApiUrl = assetApi
                }
                name.endsWith(".apk", ignoreCase = true) -> {
                    apkBrowserUrl = dlUrl
                    apkApiUrl = assetApi
                    apkSize = obj.get("size")?.asLong ?: 0L
                    if (shaFromDigest.isNotBlank()) apkDigestSha = shaFromDigest
                }
                name.endsWith(".sha256", ignoreCase = true) -> {
                    shaBrowserUrl = dlUrl
                    shaApiUrl = assetApi
                }
            }
        }

        val manifestTarget = if (preferApiAssets && isHttpsUrl(manifestApiUrl)) {
            manifestApiUrl to true
        } else {
            manifestBrowserUrl.ifBlank { manifestApiUrl } to (manifestBrowserUrl.isBlank() && isHttpsUrl(manifestApiUrl))
        }

        if (manifestTarget.first.isNotBlank()) {
            val manifestBody = runCatching {
                fetchAssetText(manifestTarget.first, manifestTarget.second)
            }.getOrNull()
            val parsed = manifestBody?.let { parseManifestJson(it, apiUrl) }
            if (parsed != null) {
                val resolvedSha = parsed.sha256.ifBlank { apkDigestSha }
                return parsed.copy(
                    sha256 = resolvedSha,
                    apkAssetApiUrl = apkApiUrl.ifBlank { parsed.apkAssetApiUrl }
                )
            }
        }

        val resolvedApkUrl = apkBrowserUrl.ifBlank { apkApiUrl }
        if (resolvedApkUrl.isBlank()) return null

        val shaTarget = if (preferApiAssets && isHttpsUrl(shaApiUrl)) {
            shaApiUrl to true
        } else {
            shaBrowserUrl.ifBlank { shaApiUrl } to (shaBrowserUrl.isBlank() && isHttpsUrl(shaApiUrl))
        }
        val shaHex = apkDigestSha.ifBlank {
            if (shaTarget.first.isNotBlank()) {
                runCatching {
                    fetchAssetText(shaTarget.first, shaTarget.second)
                        ?.trim()
                        ?.split(Regex("\\s+"))
                        ?.firstOrNull()
                        .orEmpty()
                }.getOrDefault("")
            } else ""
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
            apkUrl = resolvedApkUrl,
            sha256 = shaHex,
            sizeBytes = apkSize,
            releaseNotes = releaseNotes,
            newFeatures = parseBulletSection(releaseNotes, listOf("feature", "added", "new")),
            bugFixes = parseBulletSection(releaseNotes, listOf("fix", "bug")),
            releaseDate = publishedAt,
            mandatory = releaseNotes.contains("[mandatory]", ignoreCase = true),
            sourceUrl = apiUrl,
            apkAssetApiUrl = apkApiUrl
        )
    }

    private fun fetchFromGitHubRelease(apiUrl: String, githubToken: String): UpdateManifest? {
        val body = httpGetString(apiUrl, githubToken, acceptOctetStream = false) ?: return null
        return parseGitHubReleaseJson(
            body = body,
            apiUrl = apiUrl,
            preferApiAssets = githubToken.isNotBlank(),
            fetchAssetText = { assetUrl, isApiAsset ->
                httpGetString(assetUrl, githubToken, acceptOctetStream = isApiAsset)
            }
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
                sourceUrl = sourceUrl,
                apkAssetApiUrl = obj.str("apkAssetApiUrl")
            )
        }.getOrNull()
    }

    private fun httpGetString(
        url: String,
        token: String = "",
        acceptOctetStream: Boolean = false
    ): String? {
        val builder = Request.Builder()
            .url(url)
            .header(
                "Accept",
                if (acceptOctetStream) "application/octet-stream"
                else "application/vnd.github+json, application/json, text/plain"
            )
            .header("User-Agent", "Cailin-Android-Updater")

        if (token.isNotBlank() && (url.contains("github.com") || url.contains("githubusercontent.com"))) {
            builder.header("Authorization", "Bearer $token")
        }

        client.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                val hint = when (resp.code) {
                    404 -> "Release not found or repo is private (HTTP 404). Make repo public or add a GitHub Token in Update Settings."
                    401, 403 -> "GitHub auth or rate limit error (HTTP ${resp.code}). Check GitHub Token in Update Settings."
                    else -> "HTTP ${resp.code} from update server"
                }
                throw IllegalStateException(hint)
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
