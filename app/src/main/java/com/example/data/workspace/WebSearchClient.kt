package com.example.data.workspace

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class WebSearchResult(
    val title: String,
    val url: String,
    val snippet: String
)

class WebSearchClient(baseClient: OkHttpClient) {

    private val client = baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun searchWeb(query: String, maxResults: Int = 6): Result<List<WebSearchResult>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val encoded = URLEncoder.encode(query.trim(), "UTF-8")
                // 1. DuckDuckGo Lite HTML (clean, lightweight, no API key needed)
                val ddgLite = queryDuckDuckGoLite(encoded, maxResults)
                if (ddgLite.isNotEmpty()) return@runCatching ddgLite

                // 2. DuckDuckGo Standard HTML fallback
                val ddgHtml = queryDuckDuckGoHtml(encoded, maxResults)
                if (ddgHtml.isNotEmpty()) return@runCatching ddgHtml

                // 3. Bing HTML fallback (reliable when DDG challenges mobile IPs)
                val bingResults = queryBingHtml(encoded, maxResults)
                if (bingResults.isNotEmpty()) return@runCatching bingResults

                // 4. Fallback to Wikipedia Search API
                val wikiResults = queryWikipedia(encoded, maxResults)
                if (wikiResults.isNotEmpty()) return@runCatching wikiResults

                emptyList()
            }
        }

    suspend fun fetchPageText(url: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(url.trim())
                .header("User-Agent", MOBILE_UA)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code} fetching $url")
                val raw = resp.body?.string().orEmpty()
                stripHtml(raw).take(10_000)
            }
        }
    }

    private fun queryDuckDuckGoLite(encodedQuery: String, limit: Int): List<WebSearchResult> {
        return runCatching {
            val req = Request.Builder()
                .url("https://lite.duckduckgo.com/lite/?q=$encodedQuery")
                .header("User-Agent", MOBILE_UA)
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val html = resp.body?.string().orEmpty()
                parseDuckDuckGoLiteHtml(html, limit)
            }
        }.getOrDefault(emptyList())
    }

    private fun queryDuckDuckGoHtml(encodedQuery: String, limit: Int): List<WebSearchResult> {
        return runCatching {
            val req = Request.Builder()
                .url("https://html.duckduckgo.com/html/?q=$encodedQuery")
                .header("User-Agent", MOBILE_UA)
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val html = resp.body?.string().orEmpty()
                parseDuckDuckGoStandardHtml(html, limit)
            }
        }.getOrDefault(emptyList())
    }

    private fun queryBingHtml(encodedQuery: String, limit: Int): List<WebSearchResult> {
        return runCatching {
            val req = Request.Builder()
                .url("https://www.bing.com/search?q=$encodedQuery")
                .header("User-Agent", MOBILE_UA)
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val html = resp.body?.string().orEmpty()
                parseBingHtml(html, limit)
            }
        }.getOrDefault(emptyList())
    }

    private fun queryWikipedia(encodedQuery: String, limit: Int): List<WebSearchResult> {
        return runCatching {
            val req = Request.Builder()
                .url("https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=$limit&srsearch=$encodedQuery")
                .header("User-Agent", "OmoCodeAndroid/1.0")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val json = JSONObject(resp.body?.string().orEmpty())
                val arr = json.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
                List(arr.length()) { idx ->
                    val item = arr.getJSONObject(idx)
                    val title = item.optString("title")
                    val snippet = stripHtml(item.optString("snippet"))
                    val slug = URLEncoder.encode(title.replace(" ", "_"), "UTF-8")
                    WebSearchResult(
                        title = title,
                        url = "https://en.wikipedia.org/wiki/$slug",
                        snippet = snippet
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        fun parseDuckDuckGoLiteHtml(html: String, limit: Int = 6): List<WebSearchResult> {
            val anchorRegex = Regex(
                "<a\\s+([^>]*class=['\"][^'\"]*result-link[^'\"]*['\"][^>]*)>(.*?)</a>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )
            val hrefRegex = Regex("href=['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
            val snippetRegex = Regex(
                "<td[^>]*class=['\"][^'\"]*result-snippet[^'\"]*['\"][^>]*>(.*?)</td>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )

            val anchors = anchorRegex.findAll(html).toList()
            val snippets = snippetRegex.findAll(html).toList()
            val results = mutableListOf<WebSearchResult>()
            for (i in anchors.indices) {
                if (results.size >= limit) break
                val attrs = anchors[i].groupValues[1]
                val rawHref = hrefRegex.find(attrs)?.groupValues?.get(1) ?: continue
                val cleanUrl = unwrapDuckDuckGoUrl(decodeHtmlEntities(rawHref))
                val title = stripHtml(anchors[i].groupValues[2]).trim()
                val snippet = snippets.getOrNull(i)?.let { stripHtml(it.groupValues[1]).trim() }.orEmpty()
                if (title.isNotBlank() && cleanUrl.startsWith("http")) {
                    results += WebSearchResult(title, cleanUrl, snippet)
                }
            }
            return results
        }

        fun parseDuckDuckGoStandardHtml(html: String, limit: Int = 6): List<WebSearchResult> {
            val anchorRegex = Regex(
                "<a\\s+([^>]*class=['\"][^'\"]*result__a[^'\"]*['\"][^>]*)>(.*?)</a>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )
            val hrefRegex = Regex("href=['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
            val snippetRegex = Regex(
                "<a[^>]*class=['\"][^'\"]*result__snippet[^'\"]*['\"][^>]*>(.*?)</a>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )

            val anchors = anchorRegex.findAll(html).toList()
            val snippets = snippetRegex.findAll(html).toList()
            val results = mutableListOf<WebSearchResult>()
            for (i in anchors.indices) {
                if (results.size >= limit) break
                val attrs = anchors[i].groupValues[1]
                val rawHref = hrefRegex.find(attrs)?.groupValues?.get(1) ?: continue
                val cleanUrl = unwrapDuckDuckGoUrl(decodeHtmlEntities(rawHref))
                val title = stripHtml(anchors[i].groupValues[2]).trim()
                val snippet = snippets.getOrNull(i)?.let { stripHtml(it.groupValues[1]).trim() }.orEmpty()
                if (title.isNotBlank() && cleanUrl.startsWith("http")) {
                    results += WebSearchResult(title, cleanUrl, snippet)
                }
            }
            return results
        }

        fun parseBingHtml(html: String, limit: Int = 6): List<WebSearchResult> {
            val blockRegex = Regex(
                "<li[^>]*class=['\"][^'\"]*\\bb_algo\\b[^'\"]*['\"][^>]*>(.*?)</li>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )
            val linkRegex = Regex(
                "<h2[^>]*>.*?<a[^>]*href=['\"]([^'\"]+)['\"][^>]*>(.*?)</a>.*?</h2>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )
            val snippetRegex = Regex(
                "<p[^>]*>(.*?)</p>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )
            val results = mutableListOf<WebSearchResult>()
            for (m in blockRegex.findAll(html)) {
                if (results.size >= limit) break
                val block = m.groupValues[1]
                val linkMatch = linkRegex.find(block) ?: continue
                val url = decodeHtmlEntities(linkMatch.groupValues[1]).trim()
                val title = stripHtml(linkMatch.groupValues[2]).trim()
                val snippet = snippetRegex.find(block)?.let { stripHtml(it.groupValues[1]).trim() }.orEmpty()
                if (title.isNotBlank() && url.startsWith("http")) {
                    results += WebSearchResult(title, url, snippet)
                }
            }
            return results
        }

        fun unwrapDuckDuckGoUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            val normalized = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
            val uddgMatch = Regex("[?&]uddg=([^&]+)").find(normalized)
            if (uddgMatch != null) {
                return runCatching { URLDecoder.decode(uddgMatch.groupValues[1], "UTF-8") }
                    .getOrDefault(normalized)
            }
            return normalized
        }

        fun stripHtml(raw: String): String {
            val noScripts = raw
                .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), " ")
                .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), " ")
                .replace(Regex("<[^>]+>"), " ")
            return decodeHtmlEntities(noScripts)
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun decodeHtmlEntities(text: String): String {
            return text
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&nbsp;", " ")
        }
    }
}
