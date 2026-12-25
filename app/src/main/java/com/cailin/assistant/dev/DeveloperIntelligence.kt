package com.cailin.assistant.dev

import android.util.Base64
import com.cailin.assistant.ai.MultiLlmRouter
import com.cailin.assistant.data.LlmProviderStore
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class GitHubRepoSummary(
    val fullName: String,
    val isPrivate: Boolean,
    val defaultBranch: String,
    val description: String
)

data class ApiTestResult(
    val ok: Boolean,
    val statusCode: Int,
    val latencyMs: Long,
    val responseBody: String
)

/**
 * Developer Intelligence suite:
 * AI Coding Assistant, Debugging, Auto-Docs, GitHub Repo & Tree Inspection,
 * API Testing Client, Error Log Analyzer, and Terminal Assistant.
 */
class DeveloperIntelligence(
    private val router: MultiLlmRouter,
    private val providerStore: LlmProviderStore
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun runCodingAssistant(mode: String, input: String): String {
        val instruction = when (mode.lowercase()) {
            "generate" -> "Generate clean, production-ready code with zero placeholders."
            "debug" -> "Identify the bug, explain root cause concisely, and provide the exact corrected code."
            "docs" -> "Add clear docstrings, parameter descriptions, and concise usage comments."
            "terminal" -> "Provide exact Linux/Termux/Git/ADB shell commands, explain flags, and warn about destructive actions."
            else -> "Assist with software architecture, code review, and implementation."
        }
        val reply = router.generate(
            prompt = input,
            systemPrompt = "You are Cailin Developer Intelligence. $instruction",
            forceReasoning = true
        )
        return if (reply.ok) {
            "[${reply.providerUsed.label} · ${reply.modelUsed}]\n\n${reply.text}"
        } else {
            "Error: ${reply.error}"
        }
    }

    suspend fun analyzeErrorLog(rawLog: String): String {
        val lines = rawLog.lines()
        val exceptionLine = lines.firstOrNull {
            it.contains("Exception") || it.contains("Error") || it.contains("FATAL")
        }.orEmpty()
        val frames = lines.filter { it.trim().startsWith("at ") }.take(12).joinToString("\n")
        val prompt = """
Analyze this error log / stacktrace:
Primary signal: $exceptionLine
Top frames:
$frames

Full excerpt:
${rawLog.take(5000)}

Provide: (1) Root cause, (2) Exact file/line hint, (3) Concrete code fix.
        """.trimIndent()
        return runCodingAssistant("debug", prompt)
    }

    suspend fun listGitHubRepos(): List<GitHubRepoSummary> = withContext(Dispatchers.IO) {
        val token = providerStore.getGitHubToken()
        if (token.isBlank()) return@withContext emptyList()
        val req = Request.Builder()
            .url("https://api.github.com/user/repos?sort=updated&per_page=20")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonArray
                arr.map { el ->
                    val obj = el.asJsonObject
                    GitHubRepoSummary(
                        fullName = obj.get("full_name")?.asString.orEmpty(),
                        isPrivate = obj.get("private")?.asBoolean ?: false,
                        defaultBranch = obj.get("default_branch")?.asString ?: "main",
                        description = if (obj.has("description") && !obj.get("description").isJsonNull) {
                            obj.get("description").asString
                        } else ""
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun analyzeGitHubRepo(fullName: String, branch: String = "main"): String = withContext(Dispatchers.IO) {
        val clean = fullName.trim().removePrefix("https://github.com/").trim('/')
        val url = "https://api.github.com/repos/$clean/git/trees/$branch?recursive=1"
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
        val token = providerStore.getGitHubToken()
        if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")

        val treeLines = runCatching {
            http.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use "GitHub HTTP ${resp.code} (check repo name or token)"
                val root = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                val tree = root.getAsJsonArray("tree") ?: return@use "Empty tree"
                tree.take(120).mapNotNull { el ->
                    el.asJsonObject.get("path")?.asString
                }.joinToString("\n")
            }
        }.getOrElse { "Failed: ${it.message}" }

        if (treeLines.startsWith("GitHub HTTP") || treeLines.startsWith("Failed:")) {
            return@withContext treeLines
        }

        val reply = router.generate(
            prompt = "Analyze this repository structure for $clean ($branch):\n\n$treeLines\n\nExplain the architecture, key modules, and tech stack.",
            systemPrompt = "You are a senior software architect performing project structure analysis.",
            forceReasoning = true
        )
        if (reply.ok) "${reply.text}\n\n--- Files (${treeLines.lines().size} shown) ---\n$treeLines" else treeLines
    }

    suspend fun fetchGitHubFileAndAnalyze(fullName: String, filePath: String): String = withContext(Dispatchers.IO) {
        val cleanRepo = fullName.trim().removePrefix("https://github.com/").trim('/')
        val cleanPath = filePath.trim().trimStart('/')
        val url = "https://api.github.com/repos/$cleanRepo/contents/$cleanPath"
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
        val token = providerStore.getGitHubToken()
        if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")

        val code = runCatching {
            http.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use "GitHub HTTP ${resp.code}"
                val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                val encoded = obj.get("content")?.asString.orEmpty().replace("\n", "")
                String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
            }
        }.getOrElse { "Error: ${it.message}" }

        if (code.startsWith("GitHub HTTP") || code.startsWith("Error:")) return@withContext code
        runCodingAssistant("review", "File: $cleanRepo/$cleanPath\n\n${code.take(6500)}")
    }

    suspend fun testApiEndpoint(
        method: String,
        url: String,
        headersText: String,
        jsonBody: String
    ): ApiTestResult = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim().let {
            if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
        }
        val cleanMethod = method.trim().uppercase().ifEmpty { "GET" }
        val builder = Request.Builder().url(cleanUrl)

        headersText.lines().forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                val k = line.substring(0, idx).trim()
                val v = line.substring(idx + 1).trim()
                if (k.isNotEmpty()) builder.addHeader(k, v)
            }
        }

        if (cleanMethod in setOf("POST", "PUT", "PATCH")) {
            val body = jsonBody.ifBlank { "{}" }.toRequestBody("application/json".toMediaType())
            builder.method(cleanMethod, body)
        } else {
            builder.method(cleanMethod, null)
        }

        val started = System.currentTimeMillis()
        runCatching {
            http.newCall(builder.build()).execute().use { resp ->
                val latency = System.currentTimeMillis() - started
                val body = resp.body?.string().orEmpty().take(8000)
                ApiTestResult(resp.isSuccessful, resp.code, latency, body)
            }
        }.getOrElse {
            ApiTestResult(false, 0, System.currentTimeMillis() - started, it.message ?: "Request failed")
        }
    }
}
