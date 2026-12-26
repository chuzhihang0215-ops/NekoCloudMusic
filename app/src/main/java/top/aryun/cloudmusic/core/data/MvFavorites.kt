package top.aryun.cloudmusic.core.data

import org.json.JSONArray
import org.json.JSONObject
import top.aryun.cloudmusic.core.model.MvFavorite

/**
 * 本地「收藏的 MV」读写。
 *
 * 对齐 E-cells-Music：收藏的是本机列表，不依赖酷狗 / B 站账号；
 * 当前应用能播放 B 站投稿视频，因此保存 [MvFavorite]（bvid + 展示信息）。
 */
object MvFavorites {

    fun list(store: SessionStore): List<MvFavorite> {
        val raw = store.mvFavoritesJson
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val bvid = o.optString("bvid").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                MvFavorite(
                    bvid = bvid,
                    aid = o.optLong("aid", 0L),
                    title = o.optString("title"),
                    cover = o.optString("cover"),
                    ownerName = o.optString("ownerName"),
                    ownerMid = o.optLong("ownerMid", 0L),
                    durationSec = o.optInt("durationSec", 0),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun isFavorite(store: SessionStore, bvid: String): Boolean =
        bvid.isNotBlank() && list(store).any { it.bvid == bvid }

    /** 切换收藏；返回操作后是否已收藏。 */
    fun toggle(store: SessionStore, favorite: MvFavorite): Boolean {
        val current = list(store).toMutableList()
        val existing = current.indexOfFirst { it.bvid == favorite.bvid }
        val nowFavorite = if (existing >= 0) {
            current.removeAt(existing)
            false
        } else {
            current.add(0, favorite)
            true
        }
        store.mvFavoritesJson = JSONArray().apply {
            current.forEach { put(it.toJson()) }
        }.toString()
        return nowFavorite
    }

    fun remove(store: SessionStore, bvid: String) {
        val current = list(store).filterNot { it.bvid == bvid }
        store.mvFavoritesJson = JSONArray().apply {
            current.forEach { put(it.toJson()) }
        }.toString()
    }

    private fun MvFavorite.toJson(): JSONObject = JSONObject().apply {
        put("bvid", bvid)
        put("aid", aid)
        put("title", title)
        put("cover", cover)
        put("ownerName", ownerName)
        put("ownerMid", ownerMid)
        put("durationSec", durationSec)
    }
}
