package com.cailin.assistant.web

import android.net.Uri
import com.cailin.assistant.ai.MultiLlmRouter
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.util.concurrent.TimeUnit

data class WebSearchHit(
    val title: String,
    val url: String,
    val snippet: String
)

data class NewsHeadline(
    val title: String,
    val link: String,
    val published: String
)

data class WeatherReport(
    val locationLabel: String,
    val summary: String,
    val sourceUrl: String
)

/**
 * Internet Intelligence client: Real-Time Web Search, Summarization, Website Analysis,
 * Fact Verification, News Intelligence, Weather, Translation, Knowledge Retrieval, & Citations.
 */
class WebIntelligenceClient(
    private val router: MultiLlmRouter
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun searchWeb(query: String, limit: Int = 5): List<WebSearchHit> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()

        val hits = mutableListOf<WebSearchHit>()
        // 1. DuckDuckGo HTML lightweight search
        runCatching {
            val url = "https://html.duckduckgo.com/html/?q=${Uri.encode(clean)}"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val html = resp.body?.string().orEmpty()
                    val linkRegex = Regex("""<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
                    val snipRegex = Regex("""<a[^>]*class="result__snippet"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
                    val links = linkRegex.findAll(html).toList()
                    val snips = snipRegex.findAll(html).toList()
                    for (i in links.indices) {
                        if (hits.size >= limit) break
                        val rawHref = decodeDdgUrl(links[i].groupValues[1])
                        val title = stripHtml(links[i].groupValues[2])
                        val snip = if (i < snips.size) stripHtml(snips[i].groupValues[1]) else ""
                        if (title.isNotBlank() && rawHref.startsWith("http")) {
                            hits.add(WebSearchHit(title, rawHref, snip))
                        }
                    }
                }
            }
        }

        // 2. Wikipedia fallback/supplement
        if (hits.size < limit) {
            fetchWikipediaSummary(clean)?.let { hits.add(it) }
        }
        hits.take(limit)
    }

    suspend fun searchAndSummarize(query: String): String {
        val hits = searchWeb(query, 5)
        if (hits.isEmpty()) return "No web results found for '$query'."
        val context = hits.mapIndexed { idx, h ->
            "[${idx + 1}] ${h.title} (${h.url})\n${h.snippet}"
        }.joinToString("\n\n")
        val reply = router.generate(
            prompt = "Query: $query\n\nSearch Results:\n$context\n\nSummarize clearly with inline citations like [1], [2].",
            systemPrompt = "You are Cailin's Internet Intelligence summarizer. Always cite sources accurately."
        )
        val citations = hits.mapIndexed { idx, h -> "[${idx + 1}] ${h.title}: ${h.url}" }.joinToString("\n")
        return if (reply.ok) "${reply.text}\n\nSources:\n$citations" else "$context\n\nSources:\n$citations"
    }

    suspend fun fetchWebsiteText(url: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim().let {
            if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
        }
        runCatching {
            val req = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use "" to "HTTP ${resp.code}"
                val html = resp.body?.string().orEmpty()
                val title = Regex("""<title[^>]*>(.*?)</title>""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.get(1)?.let { stripHtml(it) }.orEmpty()
                val cleaned = html
                    .replace(Regex("""<script[\s\S]*?</script>""", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("""<style[\s\S]*?</style>""", RegexOption.IGNORE_CASE), " ")
                title to stripHtml(cleaned).take(7500)
            }
        }.getOrElse { "" to (it.message ?: "Fetch failed") }
    }

    suspend fun analyzeWebsite(url: String, question: String = "Summarize key points"): String {
        val (title, body) = fetchWebsiteText(url)
        if (body.startsWith("HTTP ") || body.isBlank()) return "Could not read website: $body"
        val reply = router.generate(
            prompt = "URL: $url\nTitle: $title\nQuestion: $question\n\nPage Text:\n$body",
            systemPrompt = "Analyze the webpage content accurately and cite the URL."
        )
        return if (reply.ok) "${reply.text}\n\nSource: $url" else body.take(1200)
    }

    suspend fun verifyFact(claim: String): String {
        val hits = searchWeb(claim, 5)
        if (hits.isEmpty()) return "Could not find web evidence to verify '$claim'."
        val evidence = hits.mapIndexed { idx, h ->
            "[${idx + 1}] ${h.title} (${h.url}): ${h.snippet}"
        }.joinToString("\n\n")
        val reply = router.generate(
            prompt = "Claim to fact-check: $claim\n\nEvidence:\n$evidence\n\nGive a verdict (Supported / Disputed / Unverified), a concise explanation, and numbered citations.",
            systemPrompt = "You are a strict fact-checker. Base verdict strictly on provided sources.",
            forceReasoning = true
        )
        val citations = hits.mapIndexed { idx, h -> "[${idx + 1}] ${h.url}" }.joinToString("\n")
        return if (reply.ok) "${reply.text}\n\nSources:\n$citations" else evidence
    }

    suspend fun fetchNews(topic: String = "world", limit: Int = 6): List<NewsHeadline> =
        withContext(Dispatchers.IO) {
            val clean = topic.trim().ifEmpty { "world" }
            val rssUrl = if (clean.equals("world", true) || clean.equals("top", true)) {
                "https://news.google.com/rss?hl=en-IN&gl=IN&ceid=IN:en"
            } else {
                "https://news.google.com/rss/search?q=${Uri.encode(clean)}&hl=en-IN&gl=IN&ceid=IN:en"
            }
            val list = mutableListOf<NewsHeadline>()
            runCatching {
                val req = Request.Builder().url(rssUrl).build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val xml = resp.body?.string().orEmpty()
                    val parser = XmlPullParserFactory.newInstance().newPullParser()
                    parser.setInput(StringReader(xml))
                    var inItem = false
                    var tag = ""
                    var title = ""
                    var link = ""
                    var pubDate = ""
                    var event = parser.eventType
                    while (event != XmlPullParser.END_DOCUMENT && list.size < limit) {
                        when (event) {
                            XmlPullParser.START_TAG -> {
                                tag = parser.name
                                if (tag == "item") {
                                    inItem = true
                                    title = ""; link = ""; pubDate = ""
                                }
                            }
                            XmlPullParser.TEXT -> if (inItem) {
                                when (tag) {
                                    "title" -> title += parser.text
                                    "link" -> link += parser.text
                                    "pubDate" -> pubDate += parser.text
                                }
                            }
                            XmlPullParser.END_TAG -> {
                                if (parser.name == "item" && inItem) {
                                    if (title.isNotBlank()) {
                                        list.add(NewsHeadline(title.trim(), link.trim(), pubDate.trim()))
                                    }
                                    inItem = false
                                }
                                tag = ""
                            }
                        }
                        event = parser.next()
                    }
                }
            }
            list
        }

    suspend fun fetchWeather(city: String): WeatherReport = withContext(Dispatchers.IO) {
        val clean = city.trim().ifEmpty { "New Delhi" }
        val geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name=${Uri.encode(clean)}&count=1"
        runCatching {
            val geoRaw = http.newCall(Request.Builder().url(geoUrl).build()).execute().use {
                it.body?.string().orEmpty()
            }
            val first = JsonParser.parseString(geoRaw).asJsonObject
                .getAsJsonArray("results")?.firstOrNull()?.asJsonObject
                ?: return@withContext WeatherReport(clean, "City '$clean' not found.", geoUrl)

            val name = first.get("name")?.asString ?: clean
            val country = first.get("country")?.asString.orEmpty()
            val lat = first.get("latitude")?.asDouble ?: 0.0
            val lon = first.get("longitude")?.asDouble ?: 0.0

            val wxUrl = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,relative_humidity_2m,apparent_temperature,wind_speed_10m&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=3"
            val wxRaw = http.newCall(Request.Builder().url(wxUrl).build()).execute().use {
                it.body?.string().orEmpty()
            }
            val wxRoot = JsonParser.parseString(wxRaw).asJsonObject
            val cur = wxRoot.getAsJsonObject("current")
            val temp = cur?.get("temperature_2m")?.asDouble
            val feels = cur?.get("apparent_temperature")?.asDouble
            val hum = cur?.get("relative_humidity_2m")?.asInt
            val wind = cur?.get("wind_speed_10m")?.asDouble

            val daily = wxRoot.getAsJsonObject("daily")
            val maxArr = daily?.getAsJsonArray("temperature_2m_max")
            val minArr = daily?.getAsJsonArray("temperature_2m_min")
            val todayRange = if (maxArr != null && minArr != null && maxArr.size() > 0) {
                "Today ${minArr[0].asDouble}°C–${maxArr[0].asDouble}°C"
            } else ""

            val summary = "$name${if (country.isNotBlank()) ", $country" else ""}: ${temp}°C (feels ${feels}°C), humidity ${hum}%, wind ${wind} km/h. $todayRange"
            WeatherReport("$name $country".trim(), summary, wxUrl)
        }.getOrElse {
            WeatherReport(clean, "Weather lookup failed: ${it.message}", geoUrl)
        }
    }

    suspend fun translate(text: String, targetLanguage: String): String {
        val reply = router.generate(
            prompt = "Translate the following text naturally into $targetLanguage. Preserve meaning and tone.\n\nText:\n$text",
            systemPrompt = "You are a precise multilingual translator."
        )
        return if (reply.ok) reply.text else reply.error
    }

    private fun fetchWikipediaSummary(query: String): WebSearchHit? = runCatching {
        val slug = Uri.encode(query.trim().replace(" ", "_"))
        val url = "https://en.wikipedia.org/api/rest_v1/page/summary/$slug"
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
            val title = obj.get("title")?.asString.orEmpty()
            val extract = obj.get("extract")?.asString.orEmpty()
            val pageUrl = obj.getAsJsonObject("content_urls")
                ?.getAsJsonObject("desktop")
                ?.get("page")?.asString
                ?: url
            if (extract.isBlank()) null else WebSearchHit(title, pageUrl, extract.take(400))
        }
    }.getOrNull()

    private fun decodeDdgUrl(href: String): String {
        val idx = href.indexOf("uddg=")
        return if (idx >= 0) {
            val sub = href.substring(idx + 5).substringBefore("&")
            Uri.decode(sub)
        } else if (href.startsWith("//")) {
            "https:$href"
        } else {
            href
        }
    }

    private fun stripHtml(raw: String): String = raw
        .replace(Regex("<[^>]+>"), " ")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}
