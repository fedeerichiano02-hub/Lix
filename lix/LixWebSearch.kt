package com.example.llama

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/** Fast public web search. DuckDuckGo HTML first, Wikipedia API as a fallback. */
object LixWebSearch {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun search(query: String, callback: (Result<String>) -> Unit) {
        if (query.isBlank()) {
            callback(Result.failure(IllegalArgumentException("Escribí qué querés buscar.")))
            return
        }
        executor.execute {
            val result = runCatching { searchBlocking(query) }
            main.post { callback(result) }
        }
    }

    fun searchBlocking(query: String): String {
        require(query.isNotBlank()) { "Escribí qué querés buscar." }
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val ddg = runCatching {
            val url = URL("https://html.duckduckgo.com/html/?q=$q")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7000
                readTimeout = 10000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36")
                setRequestProperty("Accept-Language", "es-AR,es;q=0.9,en;q=0.7")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) throw IllegalStateException("DuckDuckGo HTTP $code")
                val html = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val titleRegex = Regex("""<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                val snippetRegex = Regex("""<a[^>]*class="result__snippet"[^>]*>(.*?)</a>|<td[^>]*class="result__snippet"[^>]*>(.*?)</td>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                val titles = titleRegex.findAll(html).take(6).toList()
                if (titles.isEmpty()) throw IllegalStateException("El buscador no devolvió resultados.")
                val snippets = snippetRegex.findAll(html).take(6).toList()
                buildString {
                    append("Buscador: DuckDuckGo\nConsulta: ").append(query.trim()).append("\n\n")
                    titles.forEachIndexed { i, match ->
                        val title = clean(match.groupValues[2])
                        val rawUrl = decodeEntities(match.groupValues[1])
                        val link = if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
                        val snippet = snippets.getOrNull(i)?.let { clean(it.groupValues.drop(1).firstOrNull { v -> v.isNotBlank() } ?: "") } ?: ""
                        append(i + 1).append(". ").append(title).append("\n")
                        if (snippet.isNotBlank()) append(snippet).append("\n")
                        append(link).append("\n\n")
                    }
                }
            } finally { conn.disconnect() }
        }
        if (ddg.isSuccess) return ddg.getOrThrow()

        val wikiUrl = URL("https://es.wikipedia.org/w/api.php?action=query&list=search&srsearch=$q&utf8=1&format=json&srlimit=5")
        val conn = (wikiUrl.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 7000
            readTimeout = 10000
            setRequestProperty("User-Agent", "LixAndroidAssistant/2.0")
        }
        try {
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (code !in 200..299) throw IllegalStateException("No se pudo buscar en internet: HTTP $code")
            val results = JSONObject(raw).getJSONObject("query").getJSONArray("search")
            if (results.length() == 0) return "No encontré resultados para: ${query.trim()}"
            return buildString {
                append("Buscador alternativo: Wikipedia\nConsulta: ").append(query.trim()).append("\n\n")
                for (i in 0 until results.length()) {
                    val item = results.getJSONObject(i)
                    append(i + 1).append(". ").append(item.optString("title")).append("\n")
                    append(clean(item.optString("snippet"))).append("\n")
                    append("https://es.wikipedia.org/wiki/")
                        .append(URLEncoder.encode(item.optString("title").replace(' ', '_'), "UTF-8"))
                    append("\n\n")
                }
            }
        } finally { conn.disconnect() }
    }

    private fun clean(value: String): String = decodeEntities(value.replace(Regex("<[^>]*>"), ""))
        .replace(Regex("\\s+"), " ").trim()

    private fun decodeEntities(value: String): String = value
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'")
        .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&nbsp;", " ")
}
