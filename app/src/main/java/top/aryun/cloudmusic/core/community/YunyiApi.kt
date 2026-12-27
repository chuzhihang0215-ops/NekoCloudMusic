package top.aryun.cloudmusic.core.community

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import top.aryun.cloudmusic.core.ext.ExtPrefs
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 云逸后端（https://api.y11.top）客户端：远程公告、用户反馈、聊天室（建群 / 收发消息 / 成员）。
 * 严格按接口契约文档实现：
 * - 站点标识后台账号 admin = 3441991728（公开在客户端正常）；
 * - 站点用户密码 pass 传明文，聊天三件套字段为 admin、user、pass（不是论坛的 userpass）；
 * - feedback.php 参数为 user=后台账号、users=提交用户、title、content（内容不能含 [ ] #）；
 * - lts.php 发言成功原文是「发送成功！」但 status 可能为 "error"，必须按文案判断；
 * - 每个公网 IP 限建 1 个群：通过 lts_create 的 folder 字段写入公网 IP 的短哈希标签，
 *   lts_list.php 公开返回每条群的 folder，实现跨设备同公网 IP 去重，另叠加本机 IP 记录兜底。
 */
object YunyiApi {
    const val BASE = "https://api.y11.top"
    const val ADMIN = "3441991728"
    const val FIXED_ROOM = "ZakoBox"

    private val client = OkHttpClient.Builder()
        .connectTimeout(14, TimeUnit.SECONDS)
        .readTimeout(22, TimeUnit.SECONDS)
        .build()

    data class YunyiRoom(
        val title: String,
        val avatar: String,
        val owner: String,
        val memberCount: Int,
        val maxMembers: Int,
        val latestMessage: String,
        val latestTime: String,
        val folder: String,
        val type: String,
        val ban: Boolean,
    )

    data class YunyiMsg(
        val id: Long,
        val user: String,
        val name: String,
        val time: String,
        val message: String,
        val grade: String,
    )

    data class YunyiMember(val user: String, val name: String, val role: String)

    data class CreateRoomResult(
        val success: Boolean,
        val message: String,
        val roomName: String? = null,
        val alreadyOwned: Boolean = false,
    )

    private fun absUrl(path: String?): String {
        if (path.isNullOrBlank()) return ""
        if (path.startsWith("http")) return path
        return if (path.startsWith("/")) "$BASE$path" else "$BASE/$path"
    }

    fun avatarUrl(path: String?): String = absUrl(path)

    fun userPortrait(user: String): String = "$BASE/echoportrait.php?admin=$ADMIN&user=$user"

    private fun okText(s: String): Boolean = s.contains("成功") && !s.contains("失败")

    private fun get(path: String, params: Map<String, String> = emptyMap(), includeAdmin: Boolean = true): String {
        val base = "$BASE/$path".toHttpUrlOrNull() ?: throw IllegalStateException("无效接口地址")
        val url = base.newBuilder().apply {
            if (includeAdmin) addQueryParameter("admin", ADMIN)
            params.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        client.newCall(Request.Builder().url(url).header("User-Agent", "ZakoBox/3.4 (Android)").build())
            .execute().use { r ->
                val bytes = r.body?.bytes() ?: byteArrayOf()
                return String(bytes, Charsets.UTF_8)
            }
    }

    private fun post(
        path: String,
        params: Map<String, String>,
        includeAdmin: Boolean = true,
    ): String {
        val builder = FormBody.Builder()
        if (includeAdmin) builder.add("admin", ADMIN)
        params.forEach { (k, v) -> builder.add(k, v) }
        val req = Request.Builder().url("$BASE/$path")
            .header("User-Agent", "ZakoBox/3.4 (Android)")
            .post(builder.build())
            .build()
        client.newCall(req).execute().use { r ->
            val bytes = r.body?.bytes() ?: byteArrayOf()
            return String(bytes, Charsets.UTF_8)
        }
    }

    private fun cleanRichText(s: String): String {
        var out = s.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
        out = out.replace(Regex("""【img\d+】\d*【img\d+】"""), "[图片]")
        out = out.replace(Regex("""<[^>]+>"""), "")
        return out.trim()
    }

    // ---------------- 远程公告 ----------------

    suspend fun fetchNotice(): String = withContext(Dispatchers.IO) {
        val parts = mutableListOf<String>()
        runCatching {
            val raw = get("echouser.php", mapOf("file" to "notice")).trim()
            val isJsonError = raw.startsWith("{") && (raw.contains("\"error\"") || raw.contains("文档不存在"))
            if (raw.isNotBlank() && !isJsonError && !raw.contains("文档不存在") && !raw.contains("后台账号")) {
                parts.add(cleanRichText(raw))
            }
        }
        // 补充弹窗公告列表 notices（若后台配了多条弹窗公告）
        runCatching {
            val raw = get("echouser.php", mapOf("file" to "notices", "type" to "json")).trim()
            val arr = JSONObject(raw).optJSONArray("data")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.opt(i)
                    val text = when (item) {
                        is String -> item
                        is JSONObject -> item.optString("text").ifBlank {
                            item.optString("notice").ifBlank { item.optString("content") }
                        }
                        else -> ""
                    }
                    val cleaned = cleanRichText(text)
                    if (cleaned.isNotBlank() && parts.none { cleaned in it }) parts.add(cleaned)
                }
            }
        }
        val result = parts.joinToString("\n\n——————\n\n")
        if (result.isNotBlank()) ExtPrefs.cachedNotice = result
        result
    }

    // ---------------- 站点用户鉴权 ----------------

    suspend fun login(user: String, pass: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (user.isBlank() || pass.isBlank()) {
            return@withContext Result.failure(IllegalStateException("请输入账号和密码"))
        }
        try {
            val body = post("userlogin.php", mapOf("user" to user.trim(), "pass" to pass)).trim()
            if (body.contains("登录成功")) {
                ExtPrefs.y11User = user.trim()
                ExtPrefs.y11Pass = pass
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException(body.ifBlank { "登录失败" }))
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("网络错误：${e.message ?: e.javaClass.simpleName}"))
        }
    }

    private fun randomPass(len: Int = 8): String {
        val chars = "abcdefghjkmnpqrstuvwxyz23456789"
        return (1..len).map { chars.random() }.joinToString("")
    }

    suspend fun registerGuest(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val u = "yb" + (100_000_000..999_999_999).random().toString()
            val p = randomPass(8)
            val body = post("userregister.php", mapOf("user" to u, "pass" to p, "name" to ("Zako" + (1000..9999).random()))).trim()
            if (body.contains("注册成功")) {
                ExtPrefs.y11User = u
                ExtPrefs.y11Pass = p
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException(body.ifBlank { "注册失败" }))
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("网络错误：${e.message ?: e.javaClass.simpleName}"))
        }
    }

    private val accountMutex = Mutex()

    /** 确保有可用的站点用户（全局加锁串行，避免启动与进房并发重复注册耗尽每日限额）。 */
    suspend fun ensureAccount(): Result<Unit> = accountMutex.withLock {
        val u = ExtPrefs.y11User
        val p = ExtPrefs.y11Pass
        if (u.isNotBlank() && p.isNotBlank()) {
            val r = login(u, p)
            if (r.isSuccess) return@withLock r
        }
        val reg = registerGuest()
        if (reg.isSuccess) return@withLock reg
        val msg = reg.exceptionOrNull()?.message ?: "注册失败"
        val friendly = if (msg.contains("一天只能注册一个")) {
            "云逸服务器限制同一公网 IP 每天仅注册 1 个账号（服务器侧限制，非本软件限制）。已有账号可直接登录，登录不限次数。"
        } else msg
        return@withLock Result.failure(IllegalStateException(friendly))
    }

    // ---------------- 房间与消息 ----------------

    suspend fun fetchRooms(): List<YunyiRoom> = withContext(Dispatchers.IO) {
        val params = mutableMapOf<String, String>()
        val u = ExtPrefs.y11User
        val p = ExtPrefs.y11Pass
        if (u.isNotBlank() && p.isNotBlank()) {
            params["user"] = u
            params["pass"] = p
        }
        val raw = get("lts_list.php", params)
        val o = runCatching { JSONObject(raw) }.getOrElse {
            throw IllegalStateException(raw.trim().ifBlank { "拉取群列表失败" })
        }
        val arr = o.optJSONArray("chatrooms")
            ?: throw IllegalStateException(o.optString("message").ifBlank { "拉取群列表失败" })
        (0 until arr.length()).mapNotNull { i ->
            val it = arr.optJSONObject(i) ?: return@mapNotNull null
            val title = it.optString("title").ifBlank { it.optString("chatroom") }
            if (title.isBlank()) return@mapNotNull null
            YunyiRoom(
                title = title,
                avatar = avatarUrl(it.optString("avatar")),
                owner = it.optString("owner"),
                memberCount = it.optInt("member_count", 0),
                maxMembers = it.optInt("max_members", 0),
                latestMessage = cleanRichText(it.optString("latest_message")),
                latestTime = it.optString("latest_time"),
                folder = it.optString("folder"),
                type = it.optString("type", "all"),
                ban = it.optInt("ban", 0) == 1,
            )
        }
    }

    suspend fun fetchPublicIp(): String = withContext(Dispatchers.IO) {
        val endpoints = listOf("https://api.ipify.org", "https://ipv4.icanhazip.com")
        for (url in endpoints) {
            val text = runCatching {
                client.newCall(Request.Builder().url(url).build()).execute().use {
                    String(it.body?.bytes() ?: byteArrayOf(), Charsets.UTF_8).trim()
                }
            }.getOrNull().orEmpty()
            val m = Regex("""(\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3})""").find(text)
            if (m != null) return@withContext m.groupValues[1]
        }
        ""
    }

    private fun md5Short(s: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(s.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(14)
    }

    /** 当前公网 IP 对应的不可见标记（写入群 folder 字段，实现同公网 IP 跨设备只能建一个群）。 */
    suspend fun ipTag(ip: String): String = "ip_" + md5Short(if (ip.isBlank()) "unknown" else ip)

    /** 检查当前 IP 是否已经建过群；返回已建群名或 null。 */
    suspend fun ownedRoomOnCurrentIp(): Pair<String?, String> {
        val ip = fetchPublicIp()
        val tag = ipTag(ip)
        runCatching { fetchRooms() }.getOrNull()?.firstOrNull { it.folder.isNotBlank() && it.folder == tag }
            ?.let { return it.title to ip }
        if (ip.isNotBlank()) {
            ExtPrefs.ownedRoomForIp(ip)?.let { localTitle ->
                return localTitle to ip
            }
        }
        return null to ip
    }

    suspend fun createRoom(chatroom: String, type: String = "all", enforceIpLimit: Boolean = true): CreateRoomResult {
        val name = chatroom.trim()
        if (name.isEmpty()) return CreateRoomResult(false, "请输入群聊名称")
        if (name.length > 30) return CreateRoomResult(false, "群名不能超过 30 个字")

        val u = ExtPrefs.y11User
        val p = ExtPrefs.y11Pass
        if (u.isBlank() || p.isBlank()) {
            val acc = ensureAccount()
            if (acc.isFailure) {
                return CreateRoomResult(false, acc.exceptionOrNull()?.message ?: "请先登录站点账号")
            }
        }
        val ip: String
        val tag: String
        if (enforceIpLimit) {
            val (existing, ipGot) = ownedRoomOnCurrentIp()
            ip = ipGot
            if (existing != null) {
                return CreateRoomResult(
                    false,
                    "每个 IP 仅支持创建一个群聊。当前公网 IP 已创建过群「$existing」，可直接进入聊天。",
                    existing,
                    alreadyOwned = true,
                )
            }
            tag = ipTag(ip)
        } else {
            ip = ""
            tag = ""
        }
        return withContext(Dispatchers.IO) {
            try {
                val raw = post(
                    "lts_create.php",
                    mapOf(
                        "user" to ExtPrefs.y11User,
                        "pass" to ExtPrefs.y11Pass,
                        "chatroom" to name,
                        "type" to if (type == "invite") "invite" else "all",
                        "folder" to if (enforceIpLimit) tag else "",
                        "max_members" to "200",
                    ),
                ).trim()
                val o = runCatching { JSONObject(raw) }.getOrNull()
                val st = o?.optString("status").orEmpty()
                val msg = (o?.optString("message") ?: raw).ifBlank { raw }
                if (st == "success" || (st.isBlank() && okText(msg))) {
                    if (enforceIpLimit && ip.isNotBlank()) ExtPrefs.recordOwnedRoom(ip, name)
                    CreateRoomResult(true, msg, name)
                } else {
                    CreateRoomResult(false, msg)
                }
            } catch (e: Exception) {
                CreateRoomResult(false, "网络错误：${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    suspend fun joinRoom(room: String) = withContext(Dispatchers.IO) {
        runCatching {
            post(
                "lts.php",
                mapOf(
                    "action" to "join", "chatroom" to room,
                    "user" to ExtPrefs.y11User, "pass" to ExtPrefs.y11Pass,
                ),
            )
        }
    }

    /** 确保固定聊天室存在；不存在时由当前默认站点账号自动创建一次。 */
    suspend fun ensureFixedRoom(): Result<Unit> {
        val rooms = runCatching { fetchRooms() }.getOrNull()
        if (rooms != null && rooms.any { it.title == FIXED_ROOM }) return Result.success(Unit)
        if (ExtPrefs.y11User.isBlank() || ExtPrefs.y11Pass.isBlank()) {
            val acc = ensureAccount()
            if (acc.isFailure) return Result.failure(acc.exceptionOrNull() ?: IllegalStateException("账号未就绪"))
        }
        val r = createRoom(FIXED_ROOM, "all", enforceIpLimit = false)
        return if (r.success || r.message.contains("已存在")) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(r.message))
        }
    }

    suspend fun fetchMessages(room: String, size: Int = 50): List<YunyiMsg> = withContext(Dispatchers.IO) {
        val raw = get("lts.php", mapOf("action" to "get", "chatroom" to room, "size" to size.toString()))
        val o = runCatching { JSONObject(raw) }.getOrElse { return@withContext emptyList() }
        val arr = o.optJSONArray("messages") ?: return@withContext emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val it = arr.optJSONObject(i) ?: return@mapNotNull null
            val user = it.optString("user")
            val name = it.optString("name").ifBlank { user }
            var content = cleanRichText(it.optString("message"))
            if (content.startsWith("$name: ")) content = content.removePrefix("$name: ").trimStart()
            else if (content.startsWith("$user: ")) content = content.removePrefix("$user: ").trimStart()
            YunyiMsg(
                id = it.optLong("id", 0L),
                user = user,
                name = name,
                time = it.optString("time"),
                message = content,
                grade = it.optString("grade"),
            )
        }.sortedBy { it.id }
    }

    suspend fun sendMessage(room: String, text: String): Result<Unit> {
        val content = text.trim()
        if (content.isEmpty()) return Result.failure(IllegalStateException("消息不能为空"))
        if (ExtPrefs.y11User.isBlank() || ExtPrefs.y11Pass.isBlank()) {
            return Result.failure(IllegalStateException("尚未登录聊天账号，请点右上角「账号」登录"))
        }
        return withContext(Dispatchers.IO) {
            try {
                val raw = post(
                    "lts.php",
                    mapOf(
                        "action" to "send", "chatroom" to room,
                        "user" to ExtPrefs.y11User, "pass" to ExtPrefs.y11Pass,
                        "message" to content,
                    ),
                ).trim()
                val o = runCatching { JSONObject(raw) }.getOrNull()
                val msg = (o?.optString("message") ?: raw).trim()
                // 契约坑：send 成功也返回 status="error"，只看原文文案
                if (msg.contains("发送成功") && !msg.contains("失败")) {
                    Result.success(Unit)
                } else {
                    Result.failure(IllegalStateException(msg.ifBlank { raw }))
                }
            } catch (e: Exception) {
                Result.failure(IllegalStateException("发送失败：${e.message ?: e.javaClass.simpleName}"))
            }
        }
    }

    suspend fun fetchMembers(room: String): List<YunyiMember> = withContext(Dispatchers.IO) {
        val raw = get(
            "lts.php",
            mapOf(
                "action" to "members", "chatroom" to room,
                "user" to ExtPrefs.y11User, "pass" to ExtPrefs.y11Pass,
            ),
        )
        val arr = runCatching { JSONObject(raw).optJSONArray("members") }.getOrNull()
            ?: return@withContext emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            YunyiMember(
                user = o.optString("user"),
                name = o.optString("name").ifBlank { o.optString("user") },
                role = o.optString("role"),
            )
        }
    }

    // ---------------- 用户反馈 ----------------

    private fun cleanFeedbackForbidden(s: String): String =
        s.replace('[', '【').replace(']', '】').replace('#', '＃')

    suspend fun submitFeedback(title: String, content: String, users: String): Result<String> =
        withContext(Dispatchers.IO) {
            val t = cleanFeedbackForbidden(title.trim())
            val c = cleanFeedbackForbidden(content.trim()).take(2900)
            if (t.isBlank()) return@withContext Result.failure(IllegalStateException("请填写反馈标题"))
            if (c.isBlank()) return@withContext Result.failure(IllegalStateException("请填写反馈内容"))
            try {
                // 契约：feedback.php 的后台账号参数名叫 user，不是 admin
                val body = post(
                    "feedback.php",
                    mapOf(
                        "user" to ADMIN,
                        "users" to users.trim().ifBlank { ExtPrefs.y11User.ifBlank { "游客" } },
                        "title" to t,
                        "content" to c,
                    ),
                    includeAdmin = false,
                ).trim()
                if (body.contains("反馈成功")) {
                    val id = Regex("""ID:\s*(\d+)""").find(body)?.groupValues?.get(1)
                        ?: body.filter { it.isDigit() }.ifBlank { "0" }
                    ExtPrefs.addFeedbackRecord(id, t, c)
                    Result.success(body)
                } else {
                    Result.failure(IllegalStateException(body.ifBlank { "提交失败" }))
                }
            } catch (e: Exception) {
                Result.failure(IllegalStateException("网络错误：${e.message ?: e.javaClass.simpleName}"))
            }
        }
}
