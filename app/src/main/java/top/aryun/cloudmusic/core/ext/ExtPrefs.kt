package top.aryun.cloudmusic.core.ext

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import top.aryun.cloudmusic.core.AppGraph

/** 新功能（小说、公告反馈、聊天室）的轻量本地持久化，与主 SessionStore 隔离。 */
object ExtPrefs {
    private val prefs by lazy {
        AppGraph.applicationContext.getSharedPreferences("yuefanbox_ext", Context.MODE_PRIVATE)
    }

    // ---------- 小说阅读进度与书架 ----------

    fun saveNovelProgress(bookId: String, chapterIndex: Int, chapterTitle: String, bookTitle: String, cover: String) {
        val root = JSONObject(prefs.getString("novel_progress", "{}") ?: "{}")
        root.put(bookId, JSONObject().apply {
            put("index", chapterIndex)
            put("chapter", chapterTitle)
            put("title", bookTitle)
            put("cover", cover)
            put("time", System.currentTimeMillis())
        })
        prefs.edit().putString("novel_progress", root.toString())
            .putString("novel_last_id", bookId)
            .putString("novel_last_title", bookTitle)
            .putString("novel_last_cover", cover)
            .putInt("novel_last_index", chapterIndex)
            .apply()
    }

    fun novelProgressIndex(bookId: String): Int {
        return runCatching {
            JSONObject(prefs.getString("novel_progress", "{}") ?: "{}")
                .optJSONObject(bookId)?.optInt("index", 0) ?: 0
        }.getOrDefault(0)
    }

    data class LastRead(val bookId: String, val title: String, val cover: String, val chapterIndex: Int)

    fun lastReadNovel(): LastRead? {
        val id = prefs.getString("novel_last_id", "").orEmpty()
        if (id.isBlank()) return null
        return LastRead(
            bookId = id,
            title = prefs.getString("novel_last_title", "").orEmpty(),
            cover = prefs.getString("novel_last_cover", "").orEmpty(),
            chapterIndex = prefs.getInt("novel_last_index", 0),
        )
    }

    fun addNovelShelf(bookJson: String, bookId: String) {
        val arr = JSONArray(prefs.getString("novel_shelf", "[]") ?: "[]")
        val out = JSONArray()
        out.put(bookJson)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") != bookId) out.put(o)
        }
        val trimmed = JSONArray()
        for (i in 0 until minOf(out.length(), 60)) trimmed.put(out.get(i))
        prefs.edit().putString("novel_shelf", trimmed.toString()).apply()
    }

    fun removeNovelShelf(bookId: String) {
        val arr = JSONArray(prefs.getString("novel_shelf", "[]") ?: "[]")
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") != bookId) out.put(o)
        }
        prefs.edit().putString("novel_shelf", out.toString()).apply()
    }

    fun isInNovelShelf(bookId: String): Boolean {
        val arr = JSONArray(prefs.getString("novel_shelf", "[]") ?: "[]")
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("id") == bookId) return true
        }
        return false
    }

    fun novelShelf(): List<JSONObject> {
        val arr = JSONArray(prefs.getString("novel_shelf", "[]") ?: "[]")
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    fun cachedBookCover(bookId: String): String {
        return runCatching {
            JSONObject(prefs.getString("cover_cache", "{}") ?: "{}").optString(bookId, "")
        }.getOrDefault("")
    }

    fun cacheBookCover(bookId: String, cover: String) {
        if (bookId.isBlank() || cover.isBlank()) return
        synchronized(prefs) {
            val obj = runCatching {
                JSONObject(prefs.getString("cover_cache", "{}") ?: "{}")
            }.getOrDefault(JSONObject())
            obj.put(bookId, cover)
            prefs.edit().putString("cover_cache", obj.toString()).apply()
        }
    }

    // ---------- 云逸账号与群聊 ----------

    var y11User: String
        get() = prefs.getString("y11_user", "").orEmpty()
        set(v) = prefs.edit().putString("y11_user", v).apply()

    var y11Pass: String
        get() = prefs.getString("y11_pass", "").orEmpty()
        set(v) = prefs.edit().putString("y11_pass", v).apply()

    fun recordOwnedRoom(ip: String, room: String) {
        val obj = JSONObject(prefs.getString("owned_room_ip", "{}") ?: "{}")
        obj.put(ip, room)
        prefs.edit().putString("owned_room_ip", obj.toString()).apply()
    }

    fun ownedRoomForIp(ip: String): String? {
        val obj = JSONObject(prefs.getString("owned_room_ip", "{}") ?: "{}")
        val v = obj.optString(ip, "")
        return v.takeIf { it.isNotBlank() }
    }

    // ---------- 远程公告与用户反馈 ----------

    var cachedNotice: String
        get() = prefs.getString("cached_notice", "").orEmpty()
        set(v) = prefs.edit().putString("cached_notice", v).apply()

    var readNoticeHash: String
        get() = prefs.getString("read_notice_hash", "").orEmpty()
        set(v) = prefs.edit().putString("read_notice_hash", v).apply()

    fun addFeedbackRecord(id: String, title: String, content: String) {
        val arr = JSONArray(prefs.getString("feedback_history", "[]") ?: "[]")
        val next = JSONArray()
        next.put(JSONObject().apply {
            put("id", id)
            put("title", title)
            put("content", content)
            put("time", System.currentTimeMillis())
        })
        for (i in 0 until arr.length()) {
            if (next.length() >= 50) break
            arr.optJSONObject(i)?.let { next.put(it) }
        }
        prefs.edit().putString("feedback_history", next.toString()).apply()
    }

    fun feedbackRecords(): List<JSONObject> {
        val arr = JSONArray(prefs.getString("feedback_history", "[]") ?: "[]")
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }
}
