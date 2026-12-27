package top.aryun.cloudmusic.core.bangumi

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * 番剧条目。字段同时兼容 Bangumi 的 v0 搜索响应和 next/p1 日历响应：
 * 搜索用 name_cn / meta_tags / platform(String)，日历用 nameCN / metaTags / platform(Object)。
 */
data class BangumiSubject(
    val id: Int,
    val name: String,
    val nameCn: String,
    val summary: String,
    val cover: String,
    val date: String,
    val platform: String,
    val eps: Int,
    val totalEpisodes: Int,
    val tags: List<String>,
    val metaTags: List<String>,
    val ratingScore: Double,
    val ratingRank: Int,
    val ratingTotal: Int,
    val watchers: Int,
    val info: String,
    val infoboxCountry: String = "",
) {
    val title: String get() = nameCn.ifBlank { name }

    /** 日本 / 美国 / 中国 等；优先用片目标签，其次 infobox 的「国家/地区」。 */
    val country: String
        get() = COUNTRIES.firstOrNull { it in metaTags || it in tags }
            ?: COUNTRIES.firstOrNull { infoboxCountry.contains(it) }
            ?: infoboxCountry

    /** TV / WEB / OVA / 剧场版 等。 */
    val typeLabel: String
        get() = platform.ifBlank {
            metaTags.firstOrNull { it.equals("TV", true) || it.equals("WEB", true) || it.equals("OVA", true) }
                ?: tags.firstOrNull { it.equals("TV", true) || it.equals("WEB", true) || it.equals("OVA", true) }
                ?: ""
        }

    /** 「12话」；有总集数优先显示总集数。 */
    val episodesLabel: String
        get() {
            val n = when {
                totalEpisodes > 0 -> totalEpisodes
                eps > 0 -> eps
                else -> parseEpisodes(info)
            }
            return if (n > 0) "${n}话" else ""
        }

    /** 卡片下面的元信息：12话 · TV · 日本 */
    val metaLine: String
        get() = listOf(episodesLabel, typeLabel, country).filter { it.isNotBlank() }.joinToString(" · ")

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("name_cn", nameCn)
        put("summary", summary)
        put("cover", cover)
        put("date", date)
        put("platform", platform)
        put("eps", eps)
        put("total_episodes", totalEpisodes)
        put("tags_json", JSONArray(tags))
        put("meta_tags_json", JSONArray(metaTags))
        put("rating_score", ratingScore)
        put("rating_rank", ratingRank)
        put("rating_total", ratingTotal)
        put("watchers", watchers)
        put("info", info)
        put("infobox_country", infoboxCountry)
    }

    companion object {
        private val COUNTRIES = listOf(
            "日本", "中国", "美国", "韩国", "法国", "英国", "德国",
            "加拿大", "意大利", "西班牙", "俄罗斯", "澳大利亚", "泰国",
        )

        fun fromJson(json: JSONObject): BangumiSubject {
            val images = json.optJSONObject("images")
            fun image(key: String): String = images?.optString(key).orEmpty()
            val cover = listOf(
                image("common"), image("large"), image("medium"),
                image("small"), image("grid"), json.optString("image"),
                json.optString("cover"),
            ).firstOrNull { it.startsWith("http") }.orEmpty()

            val meta = json.optJSONArray("metaTags") ?: json.optJSONArray("meta_tags")
                ?: json.optJSONArray("meta_tags_json")
            val metaTags = meta?.let { array ->
                buildList {
                    for (i in 0 until array.length()) {
                        val s = array.optString(i).trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }
            }.orEmpty()

            val tagArray = json.optJSONArray("tags") ?: json.optJSONArray("tags_json")
            val tags = tagArray?.let { array ->
                buildList {
                    for (i in 0 until array.length()) {
                        val item = array.opt(i)
                        val s = when (item) {
                            is JSONObject -> item.optString("name")
                            else -> item?.toString().orEmpty()
                        }.trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }
            }.orEmpty()

            val infobox = json.optJSONArray("infobox")
            var infoEpisodes = 0
            var infoCountry = ""
            if (infobox != null) {
                for (i in 0 until infobox.length()) {
                    val item = infobox.optJSONObject(i) ?: continue
                    val key = item.optString("key")
                    val value = item.opt("value") ?: item.opt("values")
                    val text = when (value) {
                        is JSONArray -> buildList {
                            for (j in 0 until value.length()) {
                                val e = value.opt(j)
                                if (e is JSONObject) add(e.optString("v"))
                                else add(e?.toString().orEmpty())
                            }
                        }.joinToString(" / ")
                        else -> value?.toString().orEmpty()
                    }
                    if (key == "话数") {
                        infoEpisodes = text.trim().toIntOrNull() ?: infoEpisodes
                    }
                    if (key == "国家/地区" || key == "地区" || key == "国家") {
                        infoCountry = text.trim()
                    }
                }
            }

            val rating = json.optJSONObject("rating")
            val score = rating?.optDouble("score", 0.0) ?: json.optDouble("rating_score", 0.0)
            val rank = rating?.optInt("rank", 0) ?: json.optInt("rating_rank", 0)
            val total = rating?.optInt("total", 0) ?: json.optInt("rating_total", 0)

            val collection = json.optJSONObject("collection")
            val collectionWatchers = collection?.let {
                it.optInt("doing") + it.optInt("wish") + it.optInt("collect") +
                    it.optInt("on_hold") + it.optInt("dropped")
            } ?: 0

            val rawPlatform = json.opt("platform")
            val platform = when (rawPlatform) {
                is JSONObject -> rawPlatform.optString("typeCN")
                    .ifBlank { rawPlatform.optString("type") }
                    .ifBlank { rawPlatform.optString("alias") }
                is String -> rawPlatform
                else -> ""
            }

            val date = json.optString("date")
                .ifBlank { json.optString("air_date") }
                .ifBlank { json.optJSONObject("airtime")?.optString("date").orEmpty() }
                .ifBlank { parseDateFromInfo(json.optString("info")) }

            val eps = json.optInt("eps", 0)
            val totalEpisodes = json.optInt("total_episodes", 0)
            val parsedEps = when {
                eps > 0 -> eps
                totalEpisodes > 0 -> totalEpisodes
                infoEpisodes > 0 -> infoEpisodes
                else -> parseEpisodes(json.optString("info"))
            }
            val name = json.optString("name")
            val nameCn = json.optString("name_cn")
                .ifBlank { json.optString("nameCN") }
                .ifBlank { json.optString("nameCn") }

            return BangumiSubject(
                id = json.optInt("id"),
                name = name,
                nameCn = nameCn,
                summary = json.optString("summary"),
                cover = cover,
                date = date,
                platform = platform,
                eps = eps.coerceAtLeast(if (totalEpisodes == 0) parsedEps else 0),
                totalEpisodes = totalEpisodes,
                tags = tags,
                metaTags = metaTags,
                ratingScore = score,
                ratingRank = rank,
                ratingTotal = total,
                watchers = json.optInt("watchers", 0).takeIf { it > 0 }
                    ?: collectionWatchers.takeIf { it > 0 }
                    ?: total,
                info = json.optString("info"),
                infoboxCountry = infoCountry
                    .ifBlank { json.optString("infobox_country") }
                    .ifBlank { parseCountryFromInfo(json.optString("info")) },
            )
        }

        private fun parseEpisodes(info: String): Int {
            if (info.isBlank()) return 0
            Regex("(\\d+)\\s*话").find(info)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
            Regex("全\\s*(\\d+)\\s*话").find(info)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
            return 0
        }

        private fun parseDateFromInfo(info: String): String {
            if (info.isBlank()) return ""
            Regex("(\\d{4})年(\\d{1,2})月(\\d{1,2})日").find(info)?.let { m ->
                val y = m.groupValues[1]
                val mo = m.groupValues[2].padStart(2, '0')
                val d = m.groupValues[3].padStart(2, '0')
                return "$y-$mo-$d"
            }
            Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})").find(info)?.let { m ->
                val y = m.groupValues[1]
                val mo = m.groupValues[2].padStart(2, '0')
                val d = m.groupValues[3].padStart(2, '0')
                return "$y-$mo-$d"
            }
            return ""
        }

        private fun parseCountryFromInfo(info: String): String = COUNTRIES.firstOrNull { info.contains(it) }.orEmpty()

        fun weekdayOf(date: String): Int? {
            if (date.length < 10) return null
            return runCatching {
                val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date.substring(0, 10)) ?: return null
                val cal = Calendar.getInstance().apply { time = parsed }
                when (cal.get(Calendar.DAY_OF_WEEK)) {
                    Calendar.MONDAY -> 1
                    Calendar.TUESDAY -> 2
                    Calendar.WEDNESDAY -> 3
                    Calendar.THURSDAY -> 4
                    Calendar.FRIDAY -> 5
                    Calendar.SATURDAY -> 6
                    else -> 7
                }
            }.getOrNull()
        }

        fun todayWeekday(): Int = when (Calendar.getInstance().get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            else -> 7
        }
    }
}

data class BangumiCollectionEntry(
    val subject: BangumiSubject,
    val status: Int,
    val updatedAt: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("status", status)
        put("updated", updatedAt)
        put("subject", subject.toJson())
    }

    companion object {
        fun fromJson(json: JSONObject): BangumiCollectionEntry? {
            val subject = json.optJSONObject("subject") ?: return null
            val type = json.optInt("type", json.optInt("status", 0))
            if (type !in 1..5) return null
            return BangumiCollectionEntry(
                subject = BangumiSubject.fromJson(subject),
                status = type,
                updatedAt = json.optLong("updated", 0L),
            )
        }
    }
}

/** Bangumi 的收藏状态：1 想看，2 在看，3 看过，4 搁置，5 抛弃。 */
object BangumiStatus {
    const val WISH = 1
    const val WATCHING = 2
    const val DONE = 3
    const val ON_HOLD = 4
    const val DROPPED = 5

    /** 详情页里的选择顺序。 */
    val choices = listOf(WISH, WATCHING, DONE, ON_HOLD, DROPPED)
    /** 追番页筛选顺序：全部 + 在看、想看、看过、搁置、抛弃。 */
    val filters = listOf(0, WATCHING, WISH, DONE, ON_HOLD, DROPPED)
}
