package top.aryun.cloudmusic.core.bangumi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import top.aryun.cloudmusic.BuildConfig
import top.aryun.cloudmusic.core.net.NetworkSettings
import java.io.IOException
import java.net.URLEncoder
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Bangumi 公共接口。番剧首页、搜索和时间表优先走国内可访问的镜像：
 * api.bgmapi.com（搜索/详情）与 api.kazumi.fyi（热门/季度日历），失败再回退官方 API。
 * 追番同步使用 /v0/users/{username}/collections。
 *
 * 不要求登录；同步时才会带用户自己填写的 Access Token。
 */
object BangumiApi {
    private const val API = "https://api.bgm.tv"
    private const val NEXT = "https://next.bgm.tv"
    private const val BGMAPI = "https://api.bgmapi.com"
    private const val MIRROR = "https://api.kazumi.fyi"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun userAgent() = "YuefanBox/${BuildConfig.VERSION_NAME} (Android)"

    /** 搜索/分类/季度筛选。tag 为空时不限制标签；日期为 [start, end)。 */
    suspend fun search(
        keyword: String = "",
        tag: String? = null,
        sort: String = "heat",
        limit: Int = 30,
        offset: Int = 0,
        startDate: String? = null,
        endDate: String? = null,
    ): List<BangumiSubject> = withContext(Dispatchers.IO) {
        if (!NetworkSettings.isBangumiMirror()) {
            return@withContext searchAt(API, keyword, tag, sort, limit, offset, startDate, endDate)
        }
        val mirror = runCatching {
            searchAt(BGMAPI, keyword, tag, sort, limit, offset, startDate, endDate)
        }.getOrNull()
        if (!mirror.isNullOrEmpty()) return@withContext mirror
        val official = runCatching {
            searchAt(API, keyword, tag, sort, limit, offset, startDate, endDate)
        }
        official.getOrElse { error -> throw error }
    }

    private fun searchAt(
        host: String,
        keyword: String,
        tag: String?,
        sort: String,
        limit: Int,
        offset: Int,
        startDate: String?,
        endDate: String?,
    ): List<BangumiSubject> {
        val filter = JSONObject().apply {
            put("type", JSONArray().put(2))
            if (!tag.isNullOrBlank()) put("tag", JSONArray().put(tag))
            put("rank", JSONArray().put(">=0").put("<=99999"))
            put("nsfw", false)
            if (!startDate.isNullOrBlank() && !endDate.isNullOrBlank()) {
                put("air_date", JSONArray().put(">=$startDate").put("<$endDate"))
            }
        }
        val body = JSONObject().apply {
            put("keyword", keyword)
            put("sort", sort)
            put("filter", filter)
        }
        val url = "$host/v0/search/subjects?limit=${limit.coerceIn(1, 100)}&offset=${offset.coerceAtLeast(0)}"
        val raw = request(
            Request.Builder().url(url)
                .post(body.toString().toRequestBody(jsonMedia))
                .header("User-Agent", userAgent())
                .header("Accept", "application/json")
                .header("Content-Type", "application/json"),
        )
        val root = JSONObject(raw)
        val data = root.optJSONArray("data") ?: return emptyList()
        return buildList {
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val subject = runCatching { BangumiSubject.fromJson(item) }.getOrNull() ?: continue
                if (subject.id > 0) add(subject)
            }
        }
    }

    /** 番剧首页：优先 Kazumi 镜像热门接口，镜像失败再走搜索。 */
    suspend fun popularMirror(
        tag: String = "",
        limit: Int = 30,
        offset: Int = 0,
    ): List<BangumiSubject> = withContext(Dispatchers.IO) {
        if (!NetworkSettings.isBangumiMirror()) {
            return@withContext search(keyword = "", tag = tag, sort = "heat", limit = limit, offset = offset)
        }
        val mirror = runCatching {popularFromMirror(tag, limit, offset)}.getOrNull()
        if (!mirror.isNullOrEmpty()) return@withContext mirror
        search(keyword = "", tag = tag, sort = "heat", limit = limit, offset = offset)
    }

    private fun popularFromMirror(tag: String, limit: Int, offset: Int): List<BangumiSubject> {
        val encodedTag = URLEncoder.encode(tag, "UTF-8").replace("+", "%20")
        val url = "$MIRROR/kazumi/v1/popular/subjects?tag=$encodedTag" +
            "&limit=${limit.coerceIn(1, 100)}&offset=${offset.coerceAtLeast(0)}"
        val raw = request(
            Request.Builder().url(url)
                .header("User-Agent", userAgent())
                .header("Accept", "application/json"),
        )
        val trimmed = raw.trimStart()
        val data = if (trimmed.startsWith("[")) JSONArray(raw) else JSONObject(raw).optJSONArray("data")
        if (data == null) return emptyList()
        return buildList {
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val subject = runCatching { BangumiSubject.fromJson(item) }.getOrNull() ?: continue
                if (subject.id > 0) add(subject)
            }
        }
    }

    /** 季度/当前周日历：优先 Kazumi 镜像季度接口，失败再按日期搜索。 */
    suspend fun seasonMirror(start: String, end: String): List<List<BangumiSubject>> =
        withContext(Dispatchers.IO) {
            if (!NetworkSettings.isBangumiMirror()) return@withContext seasonFromSearch(start, end)
            val mirror = runCatching { seasonFromMirror(start, end) }.getOrNull()
            if (mirror != null && mirror.any { it.isNotEmpty() }) {
                // 镜像的封面仍指向 api.bgm.tv；用 bgmapi 搜索结果的 lain 封面替换，避免国内加载不出图。
                val covers = runCatching {
                    searchAt(BGMAPI, "", null, "heat", 100, 0, start, end)
                }.getOrNull().orEmpty().associateBy { it.id }
                return@withContext mirror.map { day ->
                    day.map { subject ->
                        val cover = covers[subject.id]?.cover.orEmpty()
                        if (cover.isNotBlank() &&
                            (subject.cover.isBlank() || subject.cover.contains("api.bgm.tv"))
                        ) {
                            subject.copy(cover = cover)
                        } else {
                            subject
                        }
                    }
                }
            }
            seasonFromSearch(start, end)
        }

    private fun seasonFromMirror(start: String, end: String): List<List<BangumiSubject>> {
        val url = "$MIRROR/kazumi/v1/calendar/season?start=$start&end=$end"
        val raw = request(
            Request.Builder().url(url)
                .header("User-Agent", userAgent())
                .header("Accept", "application/json"),
        )
        val root = JSONObject(raw)
        return (1..7).map { day ->
            val array = root.optJSONArray(day.toString()) ?: JSONArray()
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val subject = item.optJSONObject("subject") ?: continue
                    runCatching { BangumiSubject.fromJson(subject) }.getOrNull()
                        ?.takeIf { it.id > 0 }?.let { add(it) }
                }
            }
        }
    }

    private suspend fun seasonFromSearch(start: String, end: String): List<List<BangumiSubject>> {
        val list = runCatching {
            search(keyword = "", sort = "heat", limit = 100, startDate = start, endDate = end)
        }.getOrNull().orEmpty()
        val groups = List(7) { ArrayList<BangumiSubject>() }
        for (subject in list) {
            val weekday = BangumiSubject.weekdayOf(subject.date) ?: continue
            if (weekday in 1..7) groups[weekday - 1].add(subject)
        }
        return groups
    }

    fun currentSeasonRange(): DateRange {
        val cal = Calendar.getInstance()
        val month = cal.get(Calendar.MONTH) + 1
        val season = when (month) {
            in 1..3 -> 4
            in 4..6 -> 1
            in 7..9 -> 2
            else -> 3
        }
        return seasonRange(cal.get(Calendar.YEAR), season)
    }

    /** 每日放送：优先当前季度镜像日历，失败再回退 next /p1/calendar。 */
    suspend fun calendar(): List<List<BangumiSubject>> = withContext(Dispatchers.IO) {
        if (!NetworkSettings.isBangumiMirror()) return@withContext calendarFromNext()
        val range = currentSeasonRange()
        val mirror = runCatching { seasonMirror(range.start, range.end) }.getOrNull()
        if (mirror != null && mirror.any { it.isNotEmpty() }) return@withContext mirror
        calendarFromNext()
    }

    private fun calendarFromNext(): List<List<BangumiSubject>> = runCatching {
        val raw = request(
            Request.Builder().url("$NEXT/p1/calendar")
                .header("User-Agent", userAgent())
                .header("Accept", "application/json"),
        )
        val root = JSONObject(raw)
        (1..7).map { day ->
            val array = root.optJSONArray(day.toString()) ?: JSONArray()
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val subject = item.optJSONObject("subject") ?: continue
                    runCatching { BangumiSubject.fromJson(subject) }.getOrNull()
                        ?.takeIf { it.id > 0 }?.let { add(it) }
                }
            }
        }
    }.getOrElse { emptyList() }

    /** 条目详情：优先 api.bgmapi.com，失败再回退官方 v0 / next p1。 */
    suspend fun detail(id: Int): BangumiSubject? = withContext(Dispatchers.IO) {
        val hosts = if (NetworkSettings.isBangumiMirror()) listOf(BGMAPI, API) else listOf(API)
        for (host in hosts) {
            val subject = runCatching {
                JSONObject(
                    request(
                        Request.Builder().url("$host/v0/subjects/$id")
                            .header("User-Agent", userAgent())
                            .header("Accept", "application/json"),
                    ),
                )
            }.getOrNull()?.let { runCatching { BangumiSubject.fromJson(it) }.getOrNull() }
            if (subject?.id == id) return@withContext subject
        }
        runCatching {
            val next = JSONObject(
                request(
                    Request.Builder().url("$NEXT/p1/subjects/$id")
                        .header("User-Agent", userAgent())
                        .header("Accept", "application/json"),
                ),
            )
            BangumiSubject.fromJson(next).takeIf { it.id == id }
        }.getOrNull()
    }

    /** 读取指定 Bangumi 用户的番剧收藏（type 1..5）；优先 bgmapi，失败再官方 API。 */
    suspend fun userCollections(username: String, token: String = ""): List<BangumiCollectionEntry> =
        withContext(Dispatchers.IO) {
            if (username.isBlank()) return@withContext emptyList()
            if (!NetworkSettings.isBangumiMirror()) return@withContext collectionsAt(API, username, token)
            val mirror = runCatching { collectionsAt(BGMAPI, username, token) }.getOrNull()
            if (!mirror.isNullOrEmpty()) return@withContext mirror
            collectionsAt(API, username, token)
        }

    private fun collectionsAt(
        host: String,
        username: String,
        token: String,
    ): List<BangumiCollectionEntry> {
        val all = ArrayList<BangumiCollectionEntry>()
        var offset = 0
        while (offset < 1000) {
            val url = "$host/v0/users/${URLEncoder.encode(username, "UTF-8")}/collections" +
                "?subject_type=2&limit=100&offset=$offset"
            val builder = Request.Builder().url(url)
                .header("User-Agent", userAgent())
                .header("Accept", "application/json")
            if (token.isNotBlank()) builder.header("Authorization", "Bearer ${token.trim()}")
            val raw = request(builder)
            val array = parseCollectionPage(raw)
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val subjectJson = item.optJSONObject("subject") ?: continue
                val type = item.optInt("type", 0)
                if (type !in 1..5) continue
                val subject = runCatching { BangumiSubject.fromJson(subjectJson) }.getOrNull() ?: continue
                if (subject.id <= 0) continue
                all.add(BangumiCollectionEntry(subject, type, System.currentTimeMillis()))
            }
            if (array.length() < 100) break
            offset += 100
        }
        return all
    }

    private fun parseCollectionPage(raw: String): JSONArray {
        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) return JSONArray(trimmed)
        return JSONObject(trimmed).optJSONArray("data") ?: JSONArray()
    }

    private fun request(builder: Request.Builder): String {
        val response = client.newCall(builder.build()).execute()
        response.use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) {
                throw IOException("Bangumi HTTP ${r.code}: ${text.take(160)}")
            }
            return text
        }
    }

    data class DateRange(val start: String, val end: String)

    /** season: 1 春，2 夏，3 秋，4 冬。冬季按 1-3 月计算。 */
    fun seasonRange(year: Int, season: Int): DateRange {
        fun date(y: Int, m: Int) = "%04d-%02d-01".format(y, m)
        return when (season) {
            2 -> DateRange(date(year, 7), date(year, 10))
            3 -> DateRange(date(year, 10), date(year + 1, 1))
            4 -> DateRange(date(year, 1), date(year, 4))
            else -> DateRange(date(year, 4), date(year, 7))
        }
    }
}
