package top.aryun.cloudmusic.core.net

import org.json.JSONArray
import org.json.JSONObject

/**
 * 直播间协议解析：DANMU_MSG、历史消息、SuperChat、粉丝牌、表情。
 *
 * B 站 DANMU_MSG 有两代字段布局：旧版在 info[2] 给 uid/uname、info[3] 给勋章；
 * 新版把 `user` 和 `extra` 塞进 info[0][15]。这里两套都兜，和 PiliPlus 的
 * LiveRoomController 对齐；解析不到昵称的脏包直接丢弃，避免聊天区出现空白。
 */
internal object BiliLiveParser {

    fun parseDanmaku(root: JSONObject, selfUid: Long): BiliLiveMsg? {
        val info = root.optJSONArray("info") ?: return null
        val text = info.optString(1)
        val first = info.optJSONArray(0)
        val content = first?.optJSONObject(15) ?: info.optJSONObject(15)
        val user = content?.optJSONObject("user")
        val base = user?.optJSONObject("base")
        val ident = info.optJSONArray(2)

        val name = base?.optString("name").orEmpty()
            .ifBlank { ident?.optString(1).orEmpty() }
        if (name.isBlank()) return null

        val uid = user?.optLong("uid", 0L)?.takeIf { it > 0L }
            ?: ident?.optLong(0, 0L) ?: 0L
        val extra = runCatching {
            JSONObject(content?.optString("extra").orEmpty())
        }.getOrNull()

        val rgb = extra?.optInt("color", first?.optInt(2, 0xFFFFFF) ?: 0xFFFFFF)
            ?: first?.optInt(2, 0xFFFFFF)
            ?: 0xFFFFFF
        val rawMode = extra?.optInt("mode", first?.optInt(0, 1) ?: 1)
            ?: first?.optInt(0, 1)
            ?: 1
        // extra.mode 在普通弹幕里给 0；统一成旧约定的 1（滚动），4/5 才是底部/顶部。
        val mode = if (rawMode == 0) 1 else rawMode

        // 整条消息是一个表情时，B 站把表情对象放在 info[0][13]（少数历史包在 content.emoticon）。
        val emoticon = parseEmote(
            first?.optJSONObject(13) ?: content?.optJSONObject("emoticon"),
        )
        val inlineEmotes = parseEmotes(extra?.optJSONObject("emots"))

        val check = info.optJSONObject(9)
        val medal = parseMedal(user?.optJSONObject("medal")) ?: parseLegacyMedal(info.optJSONArray(3))

        val replyUid = extra?.optLong("reply_mid", 0L) ?: 0L
        val replyName = extra?.optString("reply_uname").orEmpty()
        val msgId = extra?.optString("id_str").orEmpty()
        val dmType = extra?.optInt("dm_type", 0) ?: 0
        val userLevel = user?.optInt("level", 0) ?: 0
        val guardLevel = user?.optInt("guard_level", 0) ?: 0
        val timestamp = first?.optLong(4, 0L) ?: 0L
        val timestampSec = check?.optLong("ts", 0L)?.takeIf { it > 0L }
            ?: if (timestamp > 10_000_000_000L) timestamp / 1000L else timestamp

        return BiliLiveMsg(
            text = text,
            userName = name,
            uid = uid,
            color = (0xFF000000L or (rgb.toLong() and 0xFFFFFFL)).toInt(),
            mode = mode,
            isSelf = selfUid > 0L && uid == selfUid,
            kind = BiliLiveMsgKind.CHAT,
            medalName = medal?.name.orEmpty(),
            medalLevel = medal?.level ?: 0,
            medalColorStart = medal?.colorStart.orEmpty(),
            medalColorText = medal?.colorText.orEmpty(),
            userLevel = userLevel,
            guardLevel = guardLevel,
            emoticon = emoticon,
            inlineEmotes = inlineEmotes,
            replyToName = replyName,
            replyToUid = replyUid,
            messageId = msgId,
            checkTs = check?.optLong("ts", 0L) ?: 0L,
            checkCt = check?.optString("ct").orEmpty(),
            dmType = dmType,
            timestampSec = timestampSec,
        )
    }

    /** 历史弹幕可能是对象（新格式）或数组（老格式）。 */
    fun parseHistoryItem(item: Any?, selfUid: Long): BiliLiveMsg? {
        when (item) {
            is JSONObject -> {
                val user = item.optJSONObject("user")
                val base = user?.optJSONObject("base")
                val name = base?.optString("name").orEmpty()
                    .ifBlank { item.optString("uname").ifBlank { item.optString("name") } }
                val text = item.optString("text")
                val emoticon = parseEmote(item.optJSONObject("emoticon"))
                val inlineEmotes = parseEmotes(item.optJSONObject("emots"))
                if (text.isBlank() && emoticon == null && inlineEmotes.isEmpty()) return null
                if (name.isBlank()) return null

                val uid = user?.optLong("uid", 0L)?.takeIf { it > 0L }
                    ?: item.optLong("uid", 0L)
                val reply = item.optJSONObject("reply")
                val check = item.optJSONObject("check_info")
                val medal = parseMedal(user?.optJSONObject("medal"))
                val extraEmote = (item.optJSONObject("emoticon") ?: user?.optJSONObject("emoticon"))
                return BiliLiveMsg(
                    text = text,
                    userName = name,
                    uid = uid,
                    color = 0xFFFFFFFF.toInt(),
                    mode = 1,
                    isSelf = selfUid > 0L && uid == selfUid,
                    kind = BiliLiveMsgKind.CHAT,
                    medalName = medal?.name.orEmpty(),
                    medalLevel = medal?.level ?: 0,
                    medalColorStart = medal?.colorStart.orEmpty(),
                    medalColorText = medal?.colorText.orEmpty(),
                    userLevel = user?.optInt("level", 0) ?: 0,
                    guardLevel = user?.optInt("guard_level", 0) ?: 0,
                    emoticon = parseEmote(extraEmote),
                    inlineEmotes = inlineEmotes,
                    replyToName = reply?.optString("reply_uname").orEmpty(),
                    replyToUid = reply?.optLong("reply_mid", 0L) ?: 0L,
                    messageId = item.optString("id_str"),
                    checkTs = check?.optLong("ts", 0L) ?: 0L,
                    checkCt = check?.optString("ct").orEmpty(),
                    dmType = item.optInt("dm_type", 0),
                    timestampSec = check?.optLong("ts", 0L)?.let { if (it > 10_000_000_000L) it / 1000L else it } ?: 0L,
                )
            }
            is JSONArray -> {
                val text = item.optString(1)
                val name = item.optString(2)
                if (text.isBlank() || name.isBlank()) return null
                // 兼容以前接口偶尔给到的 [uid, text, name, ...] / [mode, text, name, ...] 老结构
                val uid = item.optLong(0, 0L).takeIf { it > 100000L } ?: 0L
                return BiliLiveMsg(
                    text = text,
                    userName = name,
                    uid = uid,
                    color = 0xFFFFFFFF.toInt(),
                    isSelf = selfUid > 0L && uid == selfUid,
                )
            }
            else -> return null
        }
    }

    fun parseSuperChat(data: JSONObject): BiliSuperChat {
        val userInfo = data.optJSONObject("user_info") ?: JSONObject()
        val uinfoMedal = data.optJSONObject("uinfo")?.optJSONObject("medal")
        val medal = parseMedal(uinfoMedal)
        return BiliSuperChat(
            id = data.optLong("id", 0L),
            uid = data.optLong("uid", userInfo.optLong("uid", 0L)),
            price = data.optInt("price", 0),
            message = data.optString("message"),
            startTime = data.optLong("start_time", 0L),
            endTime = data.optLong("end_time", 0L),
            ts = data.optLong("ts", 0L),
            token = data.optString("token"),
            userName = userInfo.optString("uname"),
            userFace = userInfo.optString("face"),
            backgroundColor = data.optString("background_color"),
            backgroundBottomColor = data.optString("background_bottom_color"),
            backgroundPriceColor = data.optString("background_price_color"),
            messageFontColor = data.optString("message_font_color"),
            medalName = medal?.name.orEmpty(),
            medalLevel = medal?.level ?: 0,
            medalColorStart = medal?.colorStart.orEmpty(),
            medalColorText = medal?.colorText.orEmpty(),
        )
    }

    fun parseMedal(json: JSONObject?): BiliLiveMedal? {
        json ?: return null
        val name = json.optString("name").ifBlank { json.optString("medal_name") }
        val level = json.optInt("level", json.optInt("medal_level", 0))
        if (name.isBlank() && level <= 0) return null
        return BiliLiveMedal(
            id = json.optLong("id", json.optLong("medal_id", 0L)),
            name = name,
            level = level,
            ruid = json.optLong("ruid", 0L),
            colorStart = json.optString("v2_medal_color_start")
                .ifBlank { json.optString("medal_color_start") },
            colorText = json.optString("v2_medal_color_text")
                .ifBlank { json.optString("medal_color_text") },
            wearing = json.optInt("wearing_status", 0) == 1,
        )
    }

    /** 旧版 DANMU_MSG 的 info[3]：`[等级, 勋章名, ...]`。 */
    private fun parseLegacyMedal(arr: JSONArray?): BiliLiveMedal? {
        arr ?: return null
        val level = arr.optInt(0, 0)
        val name = arr.optString(1)
        if (name.isBlank() && level <= 0) return null
        return BiliLiveMedal(name = name, level = level)
    }

    fun parseMedalState(json: JSONObject?): BiliLiveMedalState {
        json ?: return BiliLiveMedalState()
        val current = parseMedal(json.optJSONObject("curr_show"))
        val lookup = parseMedal(json.optJSONObject("lookup_v2"))
        return BiliLiveMedalState(
            hasMedal = json.opt("up_medal") != null || current != null || lookup != null,
            current = current,
            lookup = lookup,
        )
    }

    fun parseEmote(json: JSONObject?): BiliLiveEmote? {
        json ?: return null
        val url = json.optString("url")
        val emoji = json.optString("emoji")
        if (url.isBlank() && emoji.isBlank()) return null
        return BiliLiveEmote(
            emoji = emoji,
            url = url,
            unique = json.optString("emoticon_unique"),
            width = json.optInt("width", 0),
            height = json.optInt("height", 0),
        )
    }

    fun parseEmotes(json: JSONObject?): Map<String, BiliLiveEmote> {
        json ?: return emptyMap()
        val keys = json.keys()
        val out = LinkedHashMap<String, BiliLiveEmote>()
        while (keys.hasNext()) {
            val key = keys.next()
            parseEmote(json.optJSONObject(key))?.let { out[key] = it }
        }
        return out
    }

    fun parseEmotePackages(data: JSONObject): List<BiliLiveEmotePackage> {
        val arr = data.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<BiliLiveEmotePackage>(arr.length())
        for (i in 0 until arr.length()) {
            val pkg = arr.optJSONObject(i) ?: continue
            val emoteArr = pkg.optJSONArray("emoticons") ?: continue
            val emotes = ArrayList<BiliLiveEmote>(emoteArr.length())
            for (j in 0 until emoteArr.length()) {
                parseEmote(emoteArr.optJSONObject(j))?.let(emotes::add)
            }
            if (emotes.isNotEmpty()) {
                out += BiliLiveEmotePackage(
                    packageType = pkg.optInt("pkg_type", 0),
                    cover = pkg.optString("current_cover"),
                    emotes = emotes,
                )
            }
        }
        return out
    }

    fun parseBlockInfo(data: JSONObject): BiliLiveBlockInfo {
        val shield = data.optJSONObject("shield_info")
        val keywords = mutableListOf<String>()
        val users = mutableListOf<BiliLiveBlockedUser>()
        shield?.optJSONArray("keyword_list")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(keywords::add)
        }
        shield?.optJSONArray("shield_user_list")?.let { arr ->
            for (i in 0 until arr.length()) {
                val u = arr.optJSONObject(i) ?: continue
                val uid = u.optLong("uid", 0L)
                if (uid > 0L) users += BiliLiveBlockedUser(uid, u.optString("uname"))
            }
        }
        return BiliLiveBlockInfo(
            keywords = keywords,
            users = users,
            medal = parseMedalState(data.optJSONObject("medal")),
        )
    }

    fun parseRankItems(data: JSONObject): List<BiliLiveRankItem> {
        val arr = data.optJSONArray("item") ?: return emptyList()
        val out = ArrayList<BiliLiveRankItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val medal = parseMedal(o.optJSONObject("uinfo")?.optJSONObject("medal"))
            out += BiliLiveRankItem(
                uid = o.optLong("uid", 0L),
                name = o.optString("name"),
                face = o.optString("face"),
                score = o.optLong("score", 0L),
                medalName = medal?.name.orEmpty(),
                medalLevel = medal?.level ?: 0,
            )
        }
        return out
    }

    fun parseMedalPage(data: JSONObject): BiliLiveMedalPage {
        val items = mutableListOf<BiliLiveMedalEntry>()
        fun addList(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val medal = parseMedal(o.optJSONObject("uinfo_medal")) ?: continue
                val panelMedal = o.optJSONObject("medal")
                val anchor = o.optJSONObject("anchor_info")
                items += BiliLiveMedalEntry(
                    anchorName = anchor?.optString("nick_name").orEmpty(),
                    medal = medal.copy(
                        wearing = panelMedal?.optInt("wearing_status", 0) == 1,
                    ),
                    wearing = panelMedal?.optInt("wearing_status", 0) == 1,
                    intimacy = panelMedal?.optInt("intimacy", 0) ?: 0,
                    nextIntimacy = panelMedal?.optInt("next_intimacy", 0) ?: 0,
                )
            }
        }
        addList(data.optJSONArray("special_list"))
        addList(data.optJSONArray("list"))
        return BiliLiveMedalPage(
            items = items,
            hasMore = data.optJSONObject("page_info")?.optBoolean("has_more", false) ?: false,
        )
    }

    fun parseBlockedUser(obj: JSONObject?): BiliLiveBlockedUser? {
        obj ?: return null
        val uid = obj.optLong("uid", 0L)
        val name = obj.optString("uname")
        if (uid <= 0L && name.isBlank()) return null
        return BiliLiveBlockedUser(uid, name)
    }
}
