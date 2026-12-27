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
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Bangumi 公共接口。番剧首页、搜索和时间表使用 /v0/search/subjects 与 next /p1/calendar；
 * 追番同步使用 /v0/users/{username}/collections。
 *
 * 不要求登录；同步时才会带用户自己填写的 Access Token。
 */
object BangumiApi {
    private const val API = "https://api.bgm.tv"
    private const val NEXT = "https://next.bgm.tv"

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
        val url = "$API/v0/search/subjects?limit=${limit.coerceIn(1, 100)}&offset=${offset.coerceAtLeast(0)}"
        val raw = request(
            Request.Builder().url(url)
                .post(body.toString().toRequestBody(jsonMedia))
                .header("User-Agent", userAgent())
                .header("Accept", "application/json")
                .header("Content-Type", "application/json"),
        )
        val root = JSONObject(raw)
        val data = root.optJSONArray("data") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val subject = runCatching { BangumiSubject.fromJson(item) }.getOrNull() ?: continue
                if (subject.id > 0) add(subject)
            }
        }
    }

    /** 每日放送：返回周一..周日 7 组。 */
    suspend fun calendar(): List<List<BangumiSubject>> = withContext(Dispatchers.IO) {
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
    }

    /** 条目详情；v0 失败时退回 next 的 /p1。 */
    suspend fun detail(id: Int): BangumiSubject? = withContext(Dispatchers.IO) {
        val v0 = runCatching {
            JSONObject(
                request(
                    Request.Builder().url("$API/v0/subjects/$id")
                        .header("User-Agent", userAgent())
                        .header("Accept", "application/json"),
                ),
            )
        }.getOrNull()
        if (v0 != null) {
            val subject = runCatching { BangumiSubject.fromJson(v0) }.getOrNull()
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

    /** 读取指定 Bangumi 用户的番剧收藏（type 1..5）。 */
    suspend fun userCollections(username: String, token: String = ""): List<BangumiCollectionEntry> =
        withContext(Dispatchers.IO) {
            if (username.isBlank()) return@withContext emptyList()
            val all = ArrayList<BangumiCollectionEntry>()
            var offset = 0
            while (offset < 1000) {
                val url = "$API/v0/users/${URLEncoder.encode(username, "UTF-8")}/collections" +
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
            all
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
