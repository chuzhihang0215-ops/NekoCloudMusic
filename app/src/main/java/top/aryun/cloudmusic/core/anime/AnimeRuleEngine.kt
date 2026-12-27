package top.aryun.cloudmusic.core.anime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * KazumiRules 的 XPath/API 规则执行器。
 * XPath 规则用 Jsoup 的 selectXpath；API 规则支持当前规则库用到的 GET/POST、
 * JSONPath、delimited/nested 章节和 episodePage 模板。
 */
object AnimeRuleEngine {
    const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val formMedia = "application/x-www-form-urlencoded".toMediaType()

    private val cookieJar = MemoryCookieJar()

    private val client = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun search(rule: AnimeRule, keyword: String): List<RuleSearchItem> =
        withContext(Dispatchers.IO) {
            if (rule.searchMode == "api" && rule.searchApi != null) {
                searchApi(rule, rule.searchApi, keyword)
            } else {
                searchXPath(rule, keyword)
            }
        }

    suspend fun chapters(rule: AnimeRule, source: String): List<AnimeRoad> =
        withContext(Dispatchers.IO) {
            if (rule.chapterMode == "api" && rule.chapterApi != null) {
                chaptersApi(rule, rule.chapterApi, source)
            } else {
                chaptersXPath(rule, source)
            }
        }

    private fun searchXPath(rule: AnimeRule, keyword: String): List<RuleSearchItem> {
        if (rule.searchUrl.isBlank()) return emptyList()
        val encoded = encodeQuery(keyword)
        val url = rule.searchUrl.replace("@keyword", encoded)
        val doc = if (rule.usePost) {
            val parsed = url.toHttpUrl()
            val form = FormBody.Builder()
            for (name in parsed.queryParameterNames) {
                val value = parsed.queryParameterValues(name).firstOrNull().orEmpty()
                form.add(name, value)
            }
            val base = parsed.newBuilder().query(null).build().toString()
            fetchDocument(base, method = "POST", form = form.build(), rule = rule)
        } else {
            fetchDocument(url, rule = rule)
        }
        val nodes = selectAbsolute(doc, rule.searchList)
        val out = ArrayList<RuleSearchItem>()
        for (node in nodes) {
            val listElement = node as? Element ?: continue
            val nameNode = selectRelative(listElement, rule.searchName)
            val name = textOf(nameNode).trim()
            val resultNode = selectRelative(listElement, rule.searchResult)
            val href = when {
                rule.searchResult.trim() == "." -> listElement.absUrl("href").ifBlank { listElement.attr("href") }
                resultNode is Element -> resultNode.absUrl("href").ifBlank { resultNode.attr("href") }
                else -> ""
            }.trim()
            if (name.isBlank() || href.isBlank()) continue
            val src = normalizeUrl(rule.baseUrl, href)
            if (src.isNotBlank()) out.add(RuleSearchItem(name, src))
        }
        return out
    }

    private fun chaptersXPath(rule: AnimeRule, source: String): List<AnimeRoad> {
        val url = normalizeUrl(rule.baseUrl, source)
        if (url.isBlank()) return emptyList()
        val doc = fetchDocument(url, rule = rule)
        val roads = selectAbsolute(doc, rule.chapterRoads)
        val out = ArrayList<AnimeRoad>()
        for (road in roads) {
            val roadElement = road as? Element ?: continue
            val episodeNodes = selectRelativeMany(roadElement, rule.chapterResult)
            val episodes = ArrayList<AnimeEpisode>()
            for (episodeNode in episodeNodes) {
                val episodeElement = episodeNode as? Element ?: continue
                val href = episodeElement.absUrl("href").ifBlank { episodeElement.attr("href") }.trim()
                if (href.isBlank()) continue
                val name = episodeElement.text().trim().ifBlank { "第${episodes.size + 1}集" }
                val pageUrl = normalizeUrl(rule.baseUrl, href)
                if (pageUrl.isNotBlank()) episodes.add(AnimeEpisode(name, pageUrl))
            }
            if (episodes.isNotEmpty()) {
                out.add(AnimeRoad("播放线路${out.size + 1}", episodes))
            }
        }
        return out
    }

    private fun searchApi(rule: AnimeRule, config: ApiSearchConfig, keyword: String): List<RuleSearchItem> {
        val vars = mapOf<String, Any?>("keyword" to keyword)
        val request = renderRequest(config.request, vars)
        val raw = execute(rule, request)
        val document = runCatching { JSONObject(raw) }.getOrNull()
            ?: runCatching { JSONArray(raw) }.getOrNull()
            ?: return emptyList()
        val nodes = JsonPath.read(document, config.listPath)
        val out = ArrayList<RuleSearchItem>()
        for (node in nodes) {
            val name = JsonPath.asString(JsonPath.readFirst(node, config.namePath)).trim()
            val source = JsonPath.asString(JsonPath.readFirst(node, config.sourcePath)).trim()
            if (name.isBlank() || source.isBlank()) continue
            val src = if (config.sourceTemplate.isNotBlank()) {
                config.sourceTemplate.replace("@source", encodePath(source))
            } else {
                source
            }
            val yearRaw = listOf("vod_year", "year", "pubdate", "date")
                .map { JsonPath.asString(JsonPath.readFirst(node, "\$.$it")) }
                .firstOrNull { it.isNotBlank() && it != "null" }
                .orEmpty()
            val year = Regex("\\d{4}").find(yearRaw)?.value.orEmpty()
            val remarks = listOf("vod_remarks", "remarks", "note")
                .map { JsonPath.asString(JsonPath.readFirst(node, "\$.$it")) }
                .firstOrNull { it.isNotBlank() && it != "null" }
                .orEmpty()
            out.add(RuleSearchItem(name, src, year, remarks))
        }
        return out
    }

    private fun chaptersApi(rule: AnimeRule, config: ApiChapterConfig, source: String): List<AnimeRoad> {
        val vars = mapOf<String, Any?>("source" to source)
        val request = renderRequest(config.request, vars)
        val raw = execute(rule, request)
        val document = runCatching { JSONObject(raw) }.getOrNull()
            ?: runCatching { JSONArray(raw) }.getOrNull()
            ?: return emptyList()
        return if (config.format == "delimited") {
            parseDelimitedChapters(rule, config, document, vars)
        } else {
            parseNestedChapters(rule, config, document, vars)
        }
    }

    private fun parseDelimitedChapters(
        rule: AnimeRule,
        config: ApiChapterConfig,
        document: Any?,
        rootVars: Map<String, Any?>,
    ): List<AnimeRoad> {
        val names = JsonPath.asString(JsonPath.readFirst(document, config.roadNamesPath))
        val episodesRaw = JsonPath.asString(JsonPath.readFirst(document, config.roadEpisodesPath))
        if (episodesRaw.isBlank()) return emptyList()
        val roadNames = names.split(config.roadSeparator)
        val roadGroups = episodesRaw.split(config.roadSeparator)
        val out = ArrayList<AnimeRoad>()
        for ((roadIndex, group) in roadGroups.withIndex()) {
            val episodes = ArrayList<AnimeEpisode>()
            for ((episodeIndex, entryRaw) in group.split(config.episodeSeparator).withIndex()) {
                val entry = entryRaw.trim()
                if (entry.isEmpty()) continue
                val sep = entry.indexOf(config.fieldSeparator)
                if (sep < 0) continue
                val name = entry.substring(0, sep).trim()
                val rawUrl = entry.substring(sep + config.fieldSeparator.length).trim()
                val pageUrl = resolveEpisodeUrl(
                    config, rootVars, rawUrl, roadIndex, episodeIndex, rule.baseUrl,
                )
                if (pageUrl.isBlank()) continue
                episodes.add(AnimeEpisode(name.ifBlank { "第${episodes.size + 1}集" }, pageUrl))
            }
            if (episodes.isNotEmpty()) {
                val configured = roadNames.getOrNull(roadIndex)?.trim().orEmpty()
                out.add(AnimeRoad(configured.ifBlank { "播放线路${out.size + 1}" }, episodes))
            }
        }
        return out
    }

    private fun parseNestedChapters(
        rule: AnimeRule,
        config: ApiChapterConfig,
        document: Any?,
        rootVars: Map<String, Any?>,
    ): List<AnimeRoad> {
        val hasRoads = config.roadsPath.isNotBlank()
        val roadNodes = if (hasRoads) JsonPath.read(document, config.roadsPath) else listOf(document)
        val out = ArrayList<AnimeRoad>()
        for ((roadIndex, roadNode) in roadNodes.withIndex()) {
            val roadName = if (hasRoads && config.roadNamePath.isNotBlank()) {
                JsonPath.asString(JsonPath.readFirst(roadNode, config.roadNamePath)).trim()
            } else {
                ""
            }
            val episodeNodes = JsonPath.read(roadNode, config.episodesPath)
            val episodes = ArrayList<AnimeEpisode>()
            for ((episodeIndex, episodeNode) in episodeNodes.withIndex()) {
                val name = JsonPath.asString(JsonPath.readFirst(episodeNode, config.episodeNamePath)).trim()
                val rawUrl = if (config.episodeUrlPath.isBlank()) {
                    ""
                } else {
                    JsonPath.asString(JsonPath.readFirst(episodeNode, config.episodeUrlPath)).trim()
                }
                val pageUrl = resolveEpisodeUrl(
                    config, rootVars, rawUrl, roadIndex, episodeIndex, rule.baseUrl,
                )
                if (pageUrl.isBlank()) continue
                episodes.add(AnimeEpisode(name.ifBlank { "第${episodes.size + 1}集" }, pageUrl))
            }
            if (episodes.isNotEmpty()) {
                out.add(AnimeRoad(roadName.ifBlank { "播放线路${out.size + 1}" }, episodes))
            }
        }
        return out
    }

    private fun resolveEpisodeUrl(
        config: ApiChapterConfig,
        rootVars: Map<String, Any?>,
        rawUrl: String,
        roadIndex: Int,
        episodeIndex: Int,
        baseUrl: String,
    ): String {
        val page = config.episodePage
        if (page == null) return normalizeUrl(baseUrl, rawUrl)
        if (page.url.isBlank()) return ""
        val vars = LinkedHashMap<String, Any?>(rootVars)
        vars["episodeUrl"] = rawUrl
        vars["roadIndex"] = roadIndex
        vars["roadNumber"] = roadIndex + 1
        vars["episodeIndex"] = episodeIndex
        vars["episodeNumber"] = episodeIndex + 1
        val renderedPath = renderText(page.url, vars, encode = true)
        var url = renderedPath
        val query = buildQuery(page.query, vars)
        if (query.isNotEmpty()) {
            val parsed = runCatching { url.toHttpUrl() }.getOrNull()
            if (parsed != null) {
                val builder = parsed.newBuilder()
                for ((k, v) in query) builder.addQueryParameter(k, v)
                url = builder.build().toString()
            } else {
                url += (if (url.contains('?')) "&" else "?") +
                    query.entries.joinToString("&") { "${encodeQuery(it.key)}=${encodeQuery(it.value)}" }
            }
        }
        return normalizeUrl(baseUrl, url)
    }

    private fun renderRequest(
        config: ApiRequestConfig,
        vars: Map<String, Any?>,
    ): ApiRenderRequest {
        val url = renderText(config.url, vars, encode = true)
        val query = buildQuery(config.query, vars)
        val headers = LinkedHashMap<String, String>()
        val keys = config.headers.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            headers[key] = renderValue(config.headers.opt(key), vars)?.toString().orEmpty()
        }
        val method = config.method.uppercase()
        val bodyType = config.bodyType.lowercase()
        val body = if (method == "POST" && bodyType != "none" && config.body != null) {
            when (bodyType) {
                "json" -> renderJsonValue(config.body, vars).toString().toRequestBody(jsonMedia)
                "form" -> {
                    val form = FormBody.Builder()
                    when (val rendered = renderJsonValue(config.body, vars)) {
                        is JSONObject -> {
                            val formKeys = rendered.keys()
                            while (formKeys.hasNext()) {
                                val k = formKeys.next()
                                form.add(k, rendered.opt(k)?.toString().orEmpty())
                            }
                        }
                        is JSONArray -> for (i in 0 until rendered.length()) {
                            form.add("$i", rendered.opt(i)?.toString().orEmpty())
                        }
                    }
                    form.build()
                }
                else -> null
            }
        } else {
            null
        }
        return ApiRenderRequest(method, url, query, headers, body, bodyType)
    }

    private data class ApiRenderRequest(
        val method: String,
        val url: String,
        val query: LinkedHashMap<String, String>,
        val headers: Map<String, String>,
        val body: RequestBody?,
        val bodyType: String,
    )

    private fun execute(rule: AnimeRule, request: ApiRenderRequest): String {
        val parsed = runCatching { request.url.toHttpUrl() }.getOrNull()
            ?: throw IOException("规则 URL 无效: ${request.url}")
        val builder = parsed.newBuilder()
        for ((k, v) in request.query) builder.addQueryParameter(k, v)
        val finalizedUrl = builder.build().toString()
        return fetchText(
            url = finalizedUrl,
            method = request.method,
            form = null,
            body = request.body,
            rule = rule,
            extraHeaders = request.headers,
        )
    }

    private fun buildQuery(query: JSONObject, vars: Map<String, Any?>): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        val keys = query.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val rendered = renderValue(query.opt(key), vars)
            out[renderTemplateKey(key, vars)] = rendered?.toString().orEmpty()
        }
        return out
    }

    private fun renderTemplateKey(key: String, vars: Map<String, Any?>): String =
        renderText(key, vars, encode = false)

    private fun renderJsonValue(value: Any?, vars: Map<String, Any?>): Any? = when (value) {
        is JSONObject -> JSONObject().apply {
            val keys = value.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                put(key, renderJsonValue(value.opt(key), vars))
            }
        }
        is JSONArray -> JSONArray().apply {
            for (i in 0 until value.length()) put(renderJsonValue(value.opt(i), vars))
        }
        is String -> renderValue(value, vars)
        else -> value
    }

    private fun renderValue(value: Any?, vars: Map<String, Any?>): Any? {
        if (value !is String) return value
        val exact = Regex("^@([A-Za-z_][A-Za-z0-9_]*)$").matchEntire(value)
        if (exact != null) {
            val name = exact.groupValues[1]
            return vars[name] ?: throw IOException("规则缺少模板变量 @$name")
        }
        return renderText(value, vars, encode = false)
    }

    private fun renderText(template: String, vars: Map<String, Any?>, encode: Boolean): String {
        val regex = Regex("@([A-Za-z_][A-Za-z0-9_]*)")
        return regex.replace(template) { match ->
            val name = match.groupValues[1]
            val value = vars[name] ?: return@replace match.value
            val text = value.toString()
            if (encode) encodePath(text) else text
        }
    }

    private fun fetchDocument(
        url: String,
        rule: AnimeRule,
        method: String = "GET",
        form: FormBody? = null,
    ): Document {
        val bytes = fetchBytes(url, method, form, null, rule)
        return Jsoup.parse(ByteArrayInputStream(bytes), null, url)
    }

    private fun fetchText(
        url: String,
        method: String,
        form: FormBody?,
        body: RequestBody?,
        rule: AnimeRule,
        extraHeaders: Map<String, String> = emptyMap(),
    ): String {
        val bytes = fetchBytes(url, method, form, body, rule, extraHeaders)
        return String(bytes, Charsets.UTF_8)
    }

    private fun fetchBytes(
        url: String,
        method: String,
        form: FormBody?,
        body: RequestBody?,
        rule: AnimeRule,
        extraHeaders: Map<String, String> = emptyMap(),
    ): ByteArray {
        val ua = rule.userAgent.ifBlank { DEFAULT_UA }
        val referer = rule.referer.ifBlank { rule.baseUrl }
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", ua)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.8,*/*;q=0.7")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .header("Referer", referer)
        for ((k, v) in extraHeaders) builder.header(k, v)
        when {
            method == "POST" && body != null -> builder.post(body)
            method == "POST" && form != null -> builder.post(form)
            else -> builder.get()
        }
        client.newCall(builder.build()).execute().use { response ->
            val bytes = response.body?.bytes() ?: throw IOException("规则响应为空")
            if (!response.isSuccessful) {
                throw IOException("规则 HTTP ${response.code}")
            }
            return bytes
        }
    }

    private fun selectAbsolute(root: Document, selector: String): List<Node> {
        if (selector.isBlank()) return emptyList()
        return runCatching { root.selectXpath(selector, Node::class.java) }.getOrDefault(emptyList())
    }

    private fun selectRelative(root: Element, selector: String): Node? {
        if (selector.isBlank()) return null
        if (selector.trim() == ".") return root
        val expression = relativeXPath(selector)
        return runCatching { root.selectXpath(expression, Node::class.java).firstOrNull() }.getOrNull()
    }

    private fun selectRelativeMany(root: Element, selector: String): List<Node> {
        if (selector.isBlank()) return emptyList()
        if (selector.trim() == ".") return listOf(root)
        val expression = relativeXPath(selector)
        return runCatching { root.selectXpath(expression, Node::class.java) }.getOrDefault(emptyList())
    }

    private fun relativeXPath(selector: String): String {
        val trimmed = selector.trim()
        if (trimmed.startsWith("./") || trimmed.startsWith(".//") || trimmed == ".") return trimmed
        return trimmed.split('|').joinToString(" | ") { branch ->
            val b = branch.trim()
            when {
                b.startsWith("//") -> ".$b"
                b.startsWith("/") -> ".$b"
                b == "." -> "."
                else -> ".//$b"
            }
        }
    }

    private fun textOf(node: Node?): String = when (node) {
        null -> ""
        is Element -> node.text()
        is TextNode -> node.text()
        else -> node.toString()
    }

    private fun normalizeUrl(baseUrl: String, raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        if (text.startsWith("http://") || text.startsWith("https://")) return text
        val base = baseUrl.trim().ifBlank { "https://example.com/" }
        return runCatching {
            val resolved = URI(base).resolve(text).toString()
            if (resolved.startsWith("http://") || resolved.startsWith("https://")) resolved else text
        }.getOrDefault(text)
    }

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun encodePath(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private class MemoryCookieJar : CookieJar {
        private val cookies = CopyOnWriteArrayList<Cookie>()

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            cookies.filter { it.matches(url) }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            for (cookie in cookies) {
                this.cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                if (cookie.expiresAt > System.currentTimeMillis()) this.cookies.add(cookie)
            }
        }
    }
}
