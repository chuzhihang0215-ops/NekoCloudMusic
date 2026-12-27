package top.aryun.cloudmusic.core.novel

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import top.aryun.cloudmusic.core.ext.ExtPrefs

/**
 * 小说书源客户端：书源站 `https://www.biquge365.net`（本机移动网络实测直连 HTTP 200）。
 * 规则要点（均已实机抓包 HTML 核对）：
 * - 搜索为 POST `/s.php`（表单 type=articlename&s=关键词&submit=），服务端限制 15 秒一次，结果做内存缓存并串行限流；
 * - 全部目录页为 `/newbook/{id}/`，`<ul class="info">` 内 `<li><a title="完整章节名">` 正序排列；
 * - 正文在 `<div id="txt">`，段落以 `<br>` 分隔，剔除广告 `<p>` 与站点推广行；
 * - 推荐列表走分类排行 `/sort/{类别1..8}_{页码}/`，不消耗搜索频率。
 */
object NovelApi {
    const val BASE = "https://www.biquge365.net"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"

    val categories = listOf(
        1 to "玄幻魔法",
        2 to "仙侠修真",
        3 to "都市言情",
        4 to "网游动漫",
        5 to "科幻小说",
        6 to "恐怖灵异",
        7 to "历史军事",
        8 to "其他小说",
    )

    private val cookieJar = object : CookieJar {
        private val store = mutableMapOf<String, MutableList<Cookie>>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            synchronized(store) {
                val list = store.getOrPut(url.host) { mutableListOf() }
                for (c in cookies) {
                    list.removeAll { it.name == c.name && it.path == c.path }
                    if (c.expiresAt > System.currentTimeMillis()) list.add(c)
                }
            }
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(store) {
            val list = store[url.host] ?: return emptyList()
            val now = System.currentTimeMillis()
            list.removeAll { it.expiresAt <= now }
            list.filter { it.matches(url) }
        }
    }

    private val client = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(14, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val searchMutex = Mutex()
    @Volatile private var lastSearchMs = 0L
    private val searchCache = mutableMapOf<String, Pair<Long, List<NovelBook>>>()
    private val detailCache = mutableMapOf<String, Pair<Long, Pair<NovelBook, List<NovelChapter>>>>()
    private val coverMem = ConcurrentHashMap<String, String>()

    data class NovelBook(
        val id: String,
        val title: String,
        val author: String,
        val cover: String,
        val intro: String = "",
        val category: String = "",
        val status: String = "",
        val latestChapter: String = "",
    ) {
        fun toJson(): String = org.json.JSONObject().apply {
            put("id", id); put("title", title); put("author", author); put("cover", cover)
            put("intro", intro); put("category", category); put("status", status)
        }.toString()

        companion object {
            fun fromJson(s: String): NovelBook? = runCatching {
                val o = org.json.JSONObject(s)
                NovelBook(
                    id = o.optString("id"), title = o.optString("title"), author = o.optString("author"),
                    cover = o.optString("cover"), intro = o.optString("intro"),
                    category = o.optString("category"), status = o.optString("status"),
                )
            }.getOrNull()
        }
    }

    data class NovelChapter(val title: String, val url: String)

    data class ChapterText(
        val title: String,
        val paragraphs: List<String>,
        val prevUrl: String?,
        val nextUrl: String?,
    )

    private fun httpGet(url: String): String {
        val req = Request.Builder().url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Referer", "$BASE/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("书源 HTTP ${resp.code}")
            val bytes = resp.body?.bytes() ?: byteArrayOf()
            val charset = resp.header("Content-Type")?.let { ct ->
                Regex("""charset=([a-zA-Z0-9-]+)""").find(ct)?.groupValues?.get(1)
            }
            return if (charset != null) {
                runCatching { String(bytes, charset(charset)) }.getOrDefault(String(bytes, Charsets.UTF_8))
            } else String(bytes, Charsets.UTF_8)
        }
    }

    private fun absUrl(href: String): String {
        val h = href.trim()
        return when {
            h.startsWith("http://") || h.startsWith("https://") -> h
            h.startsWith("/") -> BASE + h
            else -> "$BASE/$h"
        }
    }

    private fun decodeEntities(s: String): String {
        var out = s
        repeat(2) {
            out = out.replace("&nbsp;", " ")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&")
            out = Regex("""&#x([0-9a-fA-F]+);""").replace(out) { m ->
                runCatching { m.groupValues[1].toInt(16).toChar().toString() }.getOrDefault("")
            }
            out = Regex("""&#(\d+);""").replace(out) { m ->
                runCatching { m.groupValues[1].toInt().toChar().toString() }.getOrDefault("")
            }
        }
        return out
    }

    private fun stripTags(s: String): String =
        decodeEntities(s.replace(Regex("""<[^>]+>"""), "")).replace(Regex("""\s+"""), " ").trim()

    private fun withoutScripts(html: String): String =
        html.replace(Regex("""<script\b[\s\S]*?</script>""", RegexOption.IGNORE_CASE), "")

    private fun attr(tag: String, name: String): String? =
        Regex("""\b$name\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1)
            ?: Regex("""\b$name\s*=\s*'([^']*)'""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1)

    /** 分类排行榜（category 1..8，page 1..3），不触发搜索限流。 */
    suspend fun recommend(category: Int = 1, page: Int = 1): List<NovelBook> = withContext(Dispatchers.IO) {
        val cat = category.coerceIn(1, 8)
        val pg = page.coerceIn(1, 3)
        val html = httpGet("$BASE/sort/${cat}_${pg}/")
        parseBookListFromHtml(html, preferGengxin = true)
    }

    /** 搜索小说：带 15.5s 服务端冷却串行队列与 5 分钟结果缓存。 */
    suspend fun search(keyword: String): List<NovelBook> = withContext(Dispatchers.IO) {
        val key = keyword.trim()
        if (key.isEmpty()) return@withContext emptyList()
        synchronized(searchCache) {
            val cached = searchCache[key]
            if (cached != null && System.currentTimeMillis() - cached.first < 5 * 60_000L) {
                return@withContext cached.second
            }
        }
        searchMutex.withLock {
            // 再次进锁内复查缓存，避免并发排队重复请求
            synchronized(searchCache) {
                val cached = searchCache[key]
                if (cached != null && System.currentTimeMillis() - cached.first < 5 * 60_000L) {
                    return@withLock cached.second
                }
            }
            val now = System.currentTimeMillis()
            val waitMs = 16_000L - (now - lastSearchMs)
            if (waitMs > 0) delay(waitMs)
            lastSearchMs = System.currentTimeMillis()

            val form = FormBody.Builder()
                .add("type", "articlename")
                .add("s", key)
                .add("submit", "")
                .build()
            val req = Request.Builder().url("$BASE/s.php")
                .header("User-Agent", DESKTOP_UA)
                .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Origin", BASE)
                .header("Referer", "$BASE/")
                .post(form)
                .build()
            var body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("搜索失败 HTTP ${resp.code}")
                String(resp.body?.bytes() ?: byteArrayOf(), Charsets.UTF_8)
            }
            if (body.contains("<script>alert(") && body.contains("搜索间隔")) {
                lastSearchMs = System.currentTimeMillis()
                delay(16_000L)
                body = client.newCall(req).execute().use { resp ->
                    String(resp.body?.bytes() ?: byteArrayOf(), Charsets.UTF_8)
                }
                if (body.contains("搜索间隔")) throw IllegalStateException("书源搜索冷却中，请 15 秒后再试")
            }
            lastSearchMs = System.currentTimeMillis()
            val books = parseBookListFromHtml(body, preferGengxin = false)
            synchronized(searchCache) {
                searchCache[key] = System.currentTimeMillis() to books
            }
            return@withLock books
        }
    }

    /** 书籍详情 + 正序完整章节目录（带缓存，进阅读器不再重复拉目录）。 */
    suspend fun detail(bookId: String, forceRefresh: Boolean = false): Pair<NovelBook, List<NovelChapter>> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) {
                synchronized(detailCache) {
                    val c = detailCache[bookId]
                    if (c != null && System.currentTimeMillis() - c.first < 10 * 60_000L) return@withContext c.second
                }
            }
            val html = httpGet("$BASE/newbook/$bookId/")
            val clean = withoutScripts(html)
            val meta = mutableMapOf<String, String>()
            Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
                val tag = m.value
                val p = attr(tag, "property") ?: attr(tag, "name")
                val c = attr(tag, "content")
                if (!p.isNullOrBlank() && c != null) meta[p] = decodeEntities(c)
            }
            val title = (meta["novel:book_name"] ?: meta["title"]
                ?: Regex("""<h1[^>]*>([\s\S]*?)</h1>""").find(clean)?.groupValues?.get(1)?.let { stripTags(it) }
                ?: "小说").trim()
            val author = meta["novel:author"]?.trim().orEmpty().ifBlank {
                Regex("""作者[：:]\s*<a[^>]*>([^<]*)</a>""").find(clean)?.groupValues?.get(1)?.trim().orEmpty()
            }
            val cover = (meta["image"] ?: "").let { if (it.isBlank()) "" else absUrl(it) }
            val intro = Regex("""<div[^>]*class="x3"[^>]*>([\s\S]*?)</div>""", RegexOption.IGNORE_CASE)
                .find(clean)?.groupValues?.get(1)?.let { stripTags(it).removePrefix("简介：").trim() }.orEmpty()
            val category = meta["novel:category"].orEmpty()
            val latest = meta["novel:latest_chapter_name"].orEmpty()
            if (cover.isNotBlank()) {
                coverMem[bookId] = cover
                ExtPrefs.cacheBookCover(bookId, cover)
            }
            val book = NovelBook(bookId, title, author, cover, intro, category, meta["novel:status"].orEmpty(), latest)

            val chapters = mutableListOf<NovelChapter>()
            val seen = mutableSetOf<String>()
            val ulBlock = Regex("""<ul[^>]*class="[^"]*info[^"]*"[^>]*>([\s\S]*?)</ul>""", RegexOption.IGNORE_CASE)
                .find(clean)?.groupValues?.get(1).orEmpty()
            Regex("""<a\b[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
                .findAll(ulBlock).forEach { m ->
                    val href = m.groupValues[1]
                    if (!href.contains("/chapter/") && !href.endsWith(".html")) return@forEach
                    val tag = m.value
                    val fullTitle = attr(tag, "title")?.let { decodeEntities(it) }?.takeIf { it.isNotBlank() }
                        ?: stripTags(m.groupValues[2])
                    val url = absUrl(href)
                    if (fullTitle.isNotBlank() && seen.add(url)) {
                        chapters.add(NovelChapter(fullTitle, url))
                    }
                }
            // 兜底：若 info 列表为空，抓页内所有章节链接
            if (chapters.isEmpty()) {
                Regex("""<a\b[^>]*href="(/chapter/[^"]+)"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
                    .findAll(clean).forEach { m ->
                        val url = absUrl(m.groupValues[1])
                        val t = stripTags(m.groupValues[2])
                        if (t.isNotBlank() && seen.add(url)) chapters.add(NovelChapter(t, url))
                    }
            }
            val result = book to chapters
            synchronized(detailCache) {
                detailCache[bookId] = System.currentTimeMillis() to result
            }
            result
        }

    /** 章节正文提取（剔除站点推广段与广告行，附带上一章/下一章地址）。 */
    suspend fun chapterText(chapterUrl: String): ChapterText = withContext(Dispatchers.IO) {
        val html = httpGet(chapterUrl)
        val block = Regex("""<div\s+[^>]*id="txt"[^>]*>([\s\S]*?)</div>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
            ?: Regex("""<div\s+[^>]*id="chaptercontent"[^>]*>([\s\S]*?)</div>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1).orEmpty()

        val withoutP = block.replace(Regex("""<p\b[^>]*>[\s\S]*?</p>""", RegexOption.IGNORE_CASE), "\n")
        val withBreaks = withoutP.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
        val plain = decodeEntities(withBreaks.replace(Regex("""<[^>]+>"""), ""))
        val ads = listOf("biquge", "笔趣阁", "一秒记住", "本书首发", "????", "请收藏", "无弹窗", "最新网址")
        val paragraphs = plain.split('\n')
            .map { line -> line.replace(Regex("""[ \t 　]+"""), " ").trim() }
            .filter { line -> line.isNotEmpty() && ads.none { ad -> line.contains(ad, ignoreCase = true) } }

        val title = Regex("""<h1[^>]*>([\s\S]*?)</h1>""").find(html)?.groupValues?.get(1)?.let { stripTags(it) }
            ?: Regex("""<title>(.*?)</title>""").find(html)?.groupValues?.get(1)?.split('_')?.getOrNull(1)
            ?: "章节"
        val prev = Regex("""var\s+urlago\s*=\s*"([^"]+)"""").find(html)?.groupValues?.get(1)
            ?: Regex("""href="([^"]+)"[^>]*>\s*上一章""").find(html)?.groupValues?.get(1)
        val next = Regex("""var\s+urlnext\s*=\s*"([^"]+)"""").find(html)?.groupValues?.get(1)
            ?: Regex("""href="([^"]+)"[^>]*>\s*下一章""").find(html)?.groupValues?.get(1)
        ChapterText(
            title = title,
            paragraphs = paragraphs,
            prevUrl = prev?.takeIf { it.startsWith("/") || it.startsWith("http") }?.let { absUrl(it) },
            nextUrl = next?.takeIf { it.startsWith("/") || it.startsWith("http") }?.let { absUrl(it) },
        )
    }

    private fun cachedCover(bookId: String): String {
        val m = coverMem[bookId]
        if (!m.isNullOrBlank()) return m
        val p = ExtPrefs.cachedBookCover(bookId)
        if (p.isNotBlank()) coverMem[bookId] = p
        return p
    }

    /** 补全单本书封面：优先读缓存，否则拉轻量书籍页取 og:image（不占搜索频率）。 */
    suspend fun enrichCover(book: NovelBook): NovelBook = withContext(Dispatchers.IO) {
        if (book.cover.isNotBlank()) return@withContext book
        val cached = cachedCover(book.id)
        if (cached.isNotBlank()) return@withContext book.copy(cover = cached)
        runCatching {
            val html = httpGet("$BASE/book/${book.id}/")
            Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).firstNotNullOfOrNull { m ->
                val tag = m.value
                val prop = attr(tag, "property") ?: attr(tag, "name")
                val content = attr(tag, "content")
                if (prop == "og:image" && !content.isNullOrBlank()) absUrl(decodeEntities(content)) else null
            }
        }.getOrNull().orEmpty().let { url ->
            if (url.isNotBlank()) {
                coverMem[book.id] = url
                ExtPrefs.cacheBookCover(book.id, url)
            }
            book.copy(cover = url)
        }
    }

    /** 后台并发分批补齐列表封面，边补边回调给界面刷新（带持久化缓存，二次打开秒显）。 */
    suspend fun enrichCovers(initial: List<NovelBook>, onUpdate: (List<NovelBook>) -> Unit) {
        if (initial.isEmpty()) return
        val current = initial.toMutableList()
        val pendingIndices = current.indices.filter { current[it].cover.isBlank() }
        pendingIndices.chunked(5).forEach { batch ->
            val enriched = coroutineScope {
                batch.map { idx -> async { enrichCover(current[idx]) } }.map { it.await() }
            }
            batch.forEachIndexed { i, idx -> current[idx] = enriched[i] }
            onUpdate(current.toList())
        }
    }

    private fun parseBookListFromHtml(rawHtml: String, preferGengxin: Boolean): List<NovelBook> {
        val html = withoutScripts(rawHtml)
        val coverByTitle = mutableMapOf<String, String>()
        val coverById = mutableMapOf<String, String>()
        Regex("""<a\b[^>]*href="([^"]*/book/(\d+)/[^"]*)"[^>]*>([\s\S]{0,600}?)</a>""", RegexOption.IGNORE_CASE)
            .findAll(html).forEach { m ->
                val bid = m.groupValues[2]
                val src = Regex("""src="([^"]*files/article/image/[^"]*)""", RegexOption.IGNORE_CASE)
                    .find(m.groupValues[3])?.groupValues?.get(1)
                if (!src.isNullOrBlank()) coverById[bid] = absUrl(src)
            }
        Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
            val tag = m.value
            val src = attr(tag, "src").orEmpty()
            val alt = attr(tag, "alt").orEmpty().trim()
            if (src.contains("files/article/image/") && alt.isNotBlank()) coverByTitle[alt] = absUrl(src)
        }

        val blocks = mutableListOf<String>()
        val pattern = if (preferGengxin) "gengxin" else "search"
        Regex("""<ul[^>]*class="[^"]*$pattern[^"]*"[^>]*>([\s\S]*?)</ul>""", RegexOption.IGNORE_CASE)
            .findAll(html).forEach { blocks.add(it.groupValues[1]) }
        val scope = blocks.firstOrNull() ?: html
        val out = linkedMapOf<String, NovelBook>()
        Regex("""<li\b([^>]*)>([\s\S]*?)</li>""", RegexOption.IGNORE_CASE).findAll(scope).forEach { li ->
            val attrs = li.groupValues[1]
            if (attrs.contains("fen")) return@forEach
            val body = li.groupValues[2]
            val m = Regex("""<a\b[^>]*href="([^"]*/book/(\d+)/[^"]*)"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
                .find(body) ?: return@forEach
            val bookUrl = m.groupValues[1]
            val id = m.groupValues[2]
            val title = stripTags(m.groupValues[3]).removePrefix("《").removeSuffix("》").trim()
            if (title.isBlank()) return@forEach
            val author = Regex("""<span[^>]*class="[^"]*zuo[^"]*"[^>]*>([\s\S]*?)</span>""", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)?.let { stripTags(it) }.orEmpty()
            val latest = Regex("""<span[^>]*class="[^"]*jie[^"]*"[^>]*>([\s\S]*?)</span>""", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)?.let { stripTags(it) }.orEmpty()
            if (!out.containsKey(id)) {
                out[id] = NovelBook(
                    id = id, title = title, author = author,
                    cover = coverById[id] ?: coverByTitle[title] ?: cachedCover(id),
                    latestChapter = latest,
                )
            }
        }
        // 分类页封面若未通过 alt 对上，用封面 alt 文本本身兜底成独立卡片（前部封面榜单通常更精选）
        if (preferGengxin && coverByTitle.isNotEmpty()) {
            for ((altTitle, cov) in coverByTitle) {
                val existing = out.values.firstOrNull { it.title == altTitle }
                if (existing != null && existing.cover.isBlank()) {
                    out[existing.id] = existing.copy(cover = cov)
                }
            }
        }
        return out.values.take(30)
    }
}
