package top.aryun.cloudmusic.core.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import top.aryun.cloudmusic.core.AppGraph
import top.aryun.cloudmusic.core.model.Paged
import top.aryun.cloudmusic.core.model.ResolveResult
import top.aryun.cloudmusic.core.model.Song
import top.aryun.cloudmusic.core.model.Source
import top.aryun.cloudmusic.util.NPLogger
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 酷我音乐公开网页接口。搜索和普通歌曲取链不需要登录；带 Cookie 时按账号请求，
 * 会员歌曲由酷我自己的接口决定能不能放。
 */
object KuwoApi {

    private const val TAG = "KuwoApi"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
    private const val COVER_BASE = "https://img4.kuwo.cn/star/albumcover/500/"

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private fun cookieHeader(): String =
        AppGraph.store.cookieMap(Source.KUWO).entries.joinToString("; ") { "${it.key}=${it.value}" }

    private fun cookieValue(cookie: String, name: String): String {
        val prefix = "$name="
        return cookie.split(';').asSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith(prefix) }
            ?.substring(prefix.length)
            .orEmpty()
    }

    fun isLoggedIn(): Boolean {
        val cookie = cookieHeader()
        return cookieValue(cookie, "userid").isNotBlank() && cookieValue(cookie, "sid").isNotBlank()
    }

    private fun enc(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun text(value: String): String = value
        .replace("&nbsp;", " ")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
        .trim()

    private fun cover(value: String): String {
        if (value.isBlank()) return ""
        if (value.startsWith("http")) {
            return if (value.startsWith("http://")) "https://" + value.substring(7) else value
        }
        val slash = value.indexOf('/')
        return if (slash < 0) "" else COVER_BASE + value.substring(slash + 1)
    }

    private fun getJson(
        url: String,
        cookie: String = cookieHeader(),
        referer: String = "https://www.kuwo.cn/",
    ): JSONObject {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Referer", referer)
        if (cookie.isNotBlank()) {
            builder.header("Cookie", cookie)
            val token = cookieValue(cookie, "kw_token")
            if (token.isNotBlank()) builder.header("csrf", token)
        }
        http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) error("酷我音乐 HTTP ${response.code}")
            return JSONObject(response.body?.string().orEmpty())
        }
    }

    suspend fun searchSongs(
        keyword: String,
        page: Int = 1,
        pageSize: Int = 30,
    ): Paged<Song> = withContext(Dispatchers.IO) {
        val n = pageSize.coerceIn(1, 50)
        val p = page.coerceAtLeast(1)
        val root = getJson(
            "https://search.kuwo.cn/r.s?client=kt&cluster=0&strategy=2012&ver=mbox" +
                "&encoding=utf8&rformat=json&mobi=1&vipver=1&ft=music&newver=1" +
                "&vermerge=1&show_copyright_off=1&issubtitle=1&correct=1" +
                "&pn=${p - 1}&rn=$n&all=${enc(keyword)}",
        )
        val list = root.optJSONArray("abslist") ?: return@withContext Paged(
            emptyList(), 0, p, false,
        )
        val out = ArrayList<Song>(list.length())
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val rid = o.optString("DC_TARGETID").trim()
            if (rid.isBlank()) continue
            val name = text(o.optString("SONGNAME")).ifBlank { text(o.optString("NAME")) }
            if (name.isBlank()) continue
            out.add(
                Song(
                    id = rid,
                    name = name,
                    artist = text(o.optString("ARTIST")),
                    albumId = o.optString("ALBUMID"),
                    albumName = text(o.optString("ALBUM")),
                    cover = cover(o.optString("web_albumpic_short")),
                    durationMs = o.optLong("DURATION", 0L) * 1000L,
                    source = Source.KUWO,
                    playId = rid,
                ),
            )
        }
        val total = root.optString("TOTAL").toIntOrNull() ?: out.size
        Paged(out, total, p, p * n < total)
    }

    suspend fun songUrl(song: Song): ResolveResult = withContext(Dispatchers.IO) {
        if (song.id.isBlank()) {
            return@withContext ResolveResult("", "酷我音乐歌曲 ID 为空", source = Source.KUWO)
        }
        val cookie = cookieHeader()
        val root = runCatching {
            getJson(
                "https://wapi.kuwo.cn/api/v1/www/music/playUrl" +
                    "?type=music&httpsStatus=1&plat=web_www&mid=${enc(song.id)}",
                cookie,
            )
        }.onFailure {
            NPLogger.w(TAG, "取链失败 id=${song.id}：${it.message}")
        }.getOrNull() ?: return@withContext ResolveResult(
            "", "酷我音乐请求失败", source = Source.KUWO,
        )
        val data = root.optJSONObject("data")
        val url = data?.optString("url").orEmpty()
        if (url.isBlank()) {
            val message = root.optString("msg").ifBlank { "酷我音乐未返回可播放地址" }
            return@withContext ResolveResult("", message, source = Source.KUWO)
        }
        ResolveResult(url, source = Source.KUWO)
    }
}
