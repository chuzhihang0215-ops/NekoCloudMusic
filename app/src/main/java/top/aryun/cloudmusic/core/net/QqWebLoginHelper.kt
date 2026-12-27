package top.aryun.cloudmusic.core.net

import android.content.Context
import android.net.Uri
import java.security.SecureRandom
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import top.aryun.cloudmusic.core.AppGraph
import top.aryun.cloudmusic.core.model.Source

/**
 * QQ 一键登录（本机拉起手机 QQ 确认授权，不需要截图扫码、不跳转外部浏览器）：
 *
 * 1. 原生 OkHttp 请求官方 `ptqrshow` 取得二维码 PNG 与 `qrsig` Cookie，用项目自带的 ZXing 解出二维码原文
 *    （形如 `http://txz.qq.com/p?k=<32位key>&f=716027609`）。
 * 2. 用 `wtloginmqq://ptlogin/qlogin?qrcode=<qr原文>&schemacallback=...` 直接拉起手机 QQ 的扫码授权确认页。
 *    这条路径由 QQ 的 QrCodeWebQuickAuthHandler 在 QQ 内部走 SSO 给二维码盖章，不会像 `p=` 参数那样完成后
 *    把票据扔给外部浏览器导致弹“默认应用选择”。
 * 3. 同时 App 后台按官方参数轮询 `ptqrlogin`，用户点「确认登录」后轮询拿到状态 `0` 与 `check_sig` 地址，
 *    接着原生跑完 `check_sig`（拿 `p_skey`）→ `graph.qq.com/oauth2.0/authorize`（拿 OAuth `code`）→
 *    `musicu.fcg` 的 `QQConnectLogin.LoginServer.QQLogin`（拿 `musickey`）→ 组装 Cookie 存入 SessionStore。
 */
object QqLoginBridge {
    private const val CALLBACK_SCHEME = "nekocloudmusic"

    private const val CLIENT_ID = "100497308"
    private const val PT_APP_ID = "716027609"
    private const val DAID = "383"
    private const val S_URL = "https://graph.qq.com/oauth2.0/login_jump"
    private const val REDIRECT_URI =
        "https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https://y.qq.com/"
    private const val SCOPE = "get_user_info,get_app_friends"
    private const val MUSICU_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    private val httpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null

    /** 当前展示的二维码 PNG（与后台正在轮询的 qrsig 对应）。 */
    val qrPng = MutableStateFlow<ByteArray?>(null)
    val statusText = MutableStateFlow("")
    val successTick = MutableStateFlow(0)

    @Volatile
    private var currentPng: ByteArray? = null

    fun handleIntent(intent: android.content.Intent?) {
        // 兼容回跳深链唤起前台，无需处理参数（登录由原生轮询完成）。
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    /** 拉取一张官方 QQ 登录二维码并在后台轮询扫码/确认结果。 */
    fun prepareQrLogin(context: Context) {
        stopPolling()
        pollJob = bridgeScope.launch {
            qrPng.value = null
            statusText.value = "正在生成登录二维码…"
            try {
                val cookieMap = linkedMapOf<String, String>()
                val pngBytes = fetchQrPng(cookieMap)
                if (pngBytes == null || cookieMap["qrsig"].isNullOrBlank()) {
                    statusText.value = "二维码加载失败，请点「刷新二维码」重试"
                    return@launch
                }
                currentPng = pngBytes
                qrPng.value = pngBytes
                statusText.value = "请用手机 QQ 扫一扫下方二维码（同手机可点上方按钮直达扫一扫）"
                pollQrLogin(cookieMap)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                statusText.value = "网络异常：${e.message ?: "连接失败"}，请点击「刷新二维码」"
            }
        }
    }

    /**
     * 把当前二维码保存到系统相册，并拉起手机 QQ 扫一扫。
     * 走 QQ 官方真实的扫一扫流程（服务器视其与普通扫码一致，不触发第三方票据风控 73）。
     */
    suspend fun saveQrToAlbumAndOpenScan(context: Context): String = withContext(Dispatchers.IO) {
        val rawPng = currentPng
        var saved = false
        if (rawPng != null) {
            val png = renderQrForAlbum(rawPng) ?: rawPng
            saved = runCatching {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "QQLoginQR_${System.currentTimeMillis()}.png")
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/QQLogin")
                        put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val collection = android.provider.MediaStore.Images.Media.getContentUri("external")
                val uri = context.contentResolver.insert(collection, values) ?: return@runCatching false
                context.contentResolver.openOutputStream(uri)?.use { it.write(png) }
                    ?: return@runCatching false
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    values.clear()
                    values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                }
                true
            }.getOrDefault(false)
        }

        withContext(Dispatchers.Main) {
            // 已在本机 QQ 动态快捷方式与实机上验证的扫一扫入口：mqqapi://qrscan/open
            var scanLaunched = runCatching {
                context.startActivity(
                    android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("mqqapi://qrscan/open?source=1"))
                        .setPackage("com.tencent.mobileqq")
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                true
            }.getOrDefault(false)

            if (!scanLaunched) {
                scanLaunched = runCatching {
                    val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                        .setClassName("com.tencent.mobileqq", "com.tencent.mobileqq.activity.SplashActivity")
                        .putExtra("shortcut_jump", "mqqapi://qrscan/open?source=1")
                        .putExtra("fragment_id", 1)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
            }

            if (!scanLaunched) {
                runCatching {
                    val launch = context.packageManager.getLaunchIntentForPackage("com.tencent.mobileqq")
                        ?: return@runCatching
                    launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                }
            }
        }
        when {
            saved -> "二维码已存到相册（QQLogin 相簿），在 QQ 扫一扫右上角点「相册」选最新一张确认即可"
            else -> "已尝试拉起 QQ 扫一扫，若未自动跳请手动在 QQ 打开扫一扫"
        }
    }

    /** 小尺寸二维码最近邻放大 + 白边留白，方便 QQ 扫一扫「相册」里快速识别。 */
    private fun renderQrForAlbum(rawPng: ByteArray): ByteArray? = runCatching {
        val src = android.graphics.BitmapFactory.decodeByteArray(rawPng, 0, rawPng.size) ?: return null
        val contentSize = 480
        val margin = 56
        val total = contentSize + margin * 2
        val out = android.graphics.Bitmap.createBitmap(total, total, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(android.graphics.Color.WHITE)
        val dst = android.graphics.Rect(margin, margin, margin + contentSize, margin + contentSize)
        canvas.drawBitmap(src, null, dst, android.graphics.Paint().apply { isFilterBitmap = false })
        val bos = java.io.ByteArrayOutputStream()
        out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
        src.recycle()
        out.recycle()
        bos.toByteArray()
    }.getOrNull()

    private fun fetchQrPng(cookieMap: MutableMap<String, String>): ByteArray? {
        val url = "https://ssl.ptlogin2.qq.com/ptqrshow" +
            "?appid=$PT_APP_ID&e=2&l=M&s=3&d=72&v=4" +
            "&t=${0.1 + Math.random() * 0.8}" +
            "&daid=$DAID&pt_3rd_aid=$CLIENT_ID"
        val req = Request.Builder().url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://xui.ptlogin2.qq.com/")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            absorbSetCookies(resp.headers("Set-Cookie"), cookieMap)
            val bytes = resp.body?.bytes() ?: return null
            return if (bytes.isNotEmpty()) bytes else null
        }
    }

    private suspend fun pollQrLogin(cookieMap: MutableMap<String, String>) {
        val deadline = System.currentTimeMillis() + 180_000L
        while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
            val params = linkedMapOf(
                "u1" to S_URL,
                "ptqrtoken" to hash33(cookieMap["qrsig"].orEmpty(), 0).toString(),
                "ptredirect" to "0",
                "h" to "1",
                "t" to "1",
                "g" to "1",
                "from_ui" to "1",
                "ptlang" to "2052",
                "action" to "0-0-${System.currentTimeMillis()}",
                "js_ver" to "20102616",
                "js_type" to "1",
                "pt_uistyle" to "40",
                "aid" to PT_APP_ID,
                "daid" to DAID,
                "pt_3rd_aid" to CLIENT_ID,
                "has_onekey" to "1",
            )
            val query = params.entries.joinToString("&") {
                "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}"
            }
            val req = Request.Builder()
                .url("https://ssl.ptlogin2.qq.com/ptqrlogin?$query")
                .header("User-Agent", DESKTOP_UA)
                .header("Referer", "https://xui.ptlogin2.qq.com/")
                .header("Cookie", cookieHeader(cookieMap))
                .build()

            val body = httpClient.newCall(req).execute().use { resp ->
                absorbSetCookies(resp.headers("Set-Cookie"), cookieMap)
                resp.body?.string().orEmpty()
            }
            val m = Regex("""ptuiCB\(\s*'([^']*)'\s*,\s*'([^']*)'\s*,\s*'([^']*)'\s*,\s*'([^']*)'\s*,\s*'([^']*)'""").find(body)
            if (m == null) {
                delay(1800)
                continue
            }
            val serverMsg = m.groupValues[5]
            when (val code = m.groupValues[1]) {
                "66" -> Unit // 未扫码：保持等待文案
                "67" -> statusText.value = "QQ 已识别登录请求，请在手机 QQ 中点击「确认登录」…"
                "65" -> {
                    statusText.value = "本次登录请求已过期，请重新点击「QQ 一键登录」"
                    return
                }
                "68" -> {
                    statusText.value = "已在 QQ 中取消授权，可重新点击「QQ 一键登录」"
                    return
                }
                "0" -> {
                    val checkSigUrl = m.groupValues[3]
                    statusText.value = "QQ 已确认，正在换取 QQ 音乐登录态…"
                    android.util.Log.i("QqLogin", "ptqrlogin confirmed, checkSigUrl host=" + Uri.parse(checkSigUrl).host)
                    val result = completeSignIn(cookieMap, checkSigUrl)
                    result.onSuccess { cookies ->
                        AppGraph.store.saveCookies(Source.QQ, cookies)
                        val uinDigits = cookies["uin"].orEmpty().filter(Char::isDigit)
                        if (uinDigits.isNotEmpty()) {
                            AppGraph.store.saveDisplayName(Source.QQ, "QQ $uinDigits")
                        }
                        statusText.value = "登录成功，正在返回…"
                        bridgeScope.launch(Dispatchers.Main) {
                            successTick.value = successTick.value + 1
                        }
                    }.onFailure { err ->
                        val msg = err.message ?: "未知错误"
                        android.util.Log.e("QqLogin", "completeSignIn failed: $msg")
                        statusText.value = "换取音乐 Cookie 失败：$msg（请截图此提示发我）"
                    }
                    return
                }
                else -> {
                    statusText.value = "QQ 提示：$serverMsg（$code）" +
                        if (code == "69" || code == "70" || code == "73") "，请重新刷新二维码扫码" else ""
                    if (code != "69") return
                }
            }
            delay(1800)
        }
        if (statusText.value.startsWith("已调起") || statusText.value.startsWith("QQ 已识别")) {
            statusText.value = "等待 QQ 确认超时，请重新点击「QQ 一键登录」"
        }
    }

    private fun logStep(msg: String) {
        android.util.Log.i("QqLogin", msg)
    }

    private fun extractCode(text: String): String? {
        val m = Regex("""[?&]code=([^&#\s"']+)""").find(text) ?: return null
        return m.groupValues[1].takeIf { it.isNotBlank() }
    }

    /** check_sig 拿 p_skey → graph OAuth authorize 拿 code → musicu QQLogin 换 musickey。 */
    private suspend fun completeSignIn(
        cookieMap: MutableMap<String, String>,
        checkSigUrl: String,
    ): Result<Map<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val parsed = Uri.parse(checkSigUrl)
            val host = parsed.host.orEmpty()
            if (parsed.scheme != "https" || (host != "qq.com" && !host.endsWith(".qq.com"))) {
                throw IllegalStateException("回调地址异常: $host")
            }

            // 1. check_sig：建立 .qq.com 下的 skey / p_skey，并跟随跳转链收集 Cookie 与可能的 code
            var nextUrl: String? = checkSigUrl
            var hops = 0
            while (!nextUrl.isNullOrBlank() && hops < 6) {
                hops++
                val currentUrl = nextUrl!!
                val loc = httpClient.newCall(
                    Request.Builder().url(currentUrl)
                        .header("User-Agent", DESKTOP_UA)
                        .header("Referer", "https://xui.ptlogin2.qq.com/")
                        .header("Cookie", cookieHeader(cookieMap))
                        .build(),
                ).execute().use { resp ->
                    absorbSetCookies(resp.headers("Set-Cookie"), cookieMap)
                    logStep("redirect hop=$hops http=" + resp.code + " url=" + currentUrl.take(120))
                    val location = resp.header("Location").orEmpty()
                    if (location.isBlank()) {
                        val bodyText = resp.body?.string().orEmpty()
                        val found = extractCode(bodyText)
                        if (found != null) {
                            logStep("found code in body")
                            return@runCatching exchangeMusicKey(cookieMap, found)
                        }
                        logStep("non-redirect body head=" + bodyText.take(200))
                    }
                    location
                }
                if (loc.isBlank()) break
                extractCode(loc)?.let { code ->
                    logStep("found code in Location at hop=$hops")
                    return@runCatching exchangeMusicKey(cookieMap, code)
                }
                nextUrl = runCatching {
                    currentUrl.toHttpUrlOrNull()?.resolve(loc)?.toString()
                }.getOrNull()
                if (nextUrl?.contains("graph.qq.com/oauth2.0/login_jump") == true) {
                    logStep("reached login_jump; stop auto-hop and use explicit authorize")
                    break
                }
            }

            val pSkey = cookieMap["p_skey"].orEmpty()
            logStep("after check_sig: hasPSkey=" + pSkey.isNotEmpty() + " keys=" + cookieMap.keys.joinToString(","))
            if (pSkey.isEmpty()) throw IllegalStateException("check_sig 未下发 p_skey")
            if (cookieMap["uin"].isNullOrBlank()) {
                val puin = cookieMap["p_uin"].orEmpty().ifBlank { cookieMap["pt2gguin"].orEmpty() }
                if (puin.isNotBlank()) cookieMap["uin"] = puin
            }

            // 2. 走 OAuth authorize 换 code（qm-api-rs 同款 authorize 表单）
            val state = "state"
            val scope = SCOPE
            val form = FormBody.Builder()
                .add("response_type", "code")
                .add("client_id", CLIENT_ID)
                .add("redirect_uri", REDIRECT_URI)
                .add("scope", scope)
                .add("state", state)
                .add("switch", "")
                .add("from_ptlogin", "1")
                .add("src", "1")
                .add("update_auth", "1")
                .add("openapi", "1010_1030")
                .add("g_tk", hash33(pSkey, 5381).toString())
                .add("auth_time", System.currentTimeMillis().toString())
                .add("ui", randomHex(16))
                .build()

            var authCode: String? = null
            var authDebug = ""
            val candidates = listOf(
                "POST" to "https://graph.qq.com/oauth2.0/authorize",
                "GET" to ("https://graph.qq.com/oauth2.0/authorize?response_type=code&client_id=$CLIENT_ID" +
                    "&redirect_uri=" + URLEncoder.encode(REDIRECT_URI, "UTF-8") +
                    "&scope=" + URLEncoder.encode(SCOPE, "UTF-8") + "&state=$state"),
            )
            for ((method, url) in candidates) {
                httpClient.newCall(
                    (Request.Builder().url(url).apply {
                        if (method == "POST") post(form)
                    })
                        .header("User-Agent", DESKTOP_UA)
                        .header("Referer", "https://graph.qq.com/")
                        .header("Origin", "https://graph.qq.com")
                        .header("Cookie", cookieHeader(cookieMap))
                        .build(),
                ).execute().use { resp ->
                    absorbSetCookies(resp.headers("Set-Cookie"), cookieMap)
                    val loc = resp.header("Location").orEmpty()
                    val bodyText = if (loc.isBlank()) resp.body?.string().orEmpty() else ""
                    authCode = extractCode(loc) ?: extractCode(bodyText)
                    authDebug = "${method} HTTP ${resp.code} locHost=" + Uri.parse(loc).host +
                        " bodyHead=" + bodyText.take(160).replace('\n', ' ')
                    logStep("authorize result: $authDebug")
                    if (!authCode.isNullOrBlank()) return@use
                }
                if (!authCode.isNullOrBlank()) break
            }

            if (authCode.isNullOrBlank()) {
                throw IllegalStateException("OAuth 未返回 code（$authDebug）")
            }
            exchangeMusicKey(cookieMap, authCode!!)
        }
    }

    private fun exchangeMusicKey(
        cookieMap: MutableMap<String, String>,
        code: String,
    ): Map<String, String> {
        val payload = JSONObject().apply {
            put("comm", JSONObject().apply {
                put("g_tk", hash33(cookieMap["qm_keyst"].orEmpty(), 5381))
                put("platform", "yqq")
                put("ct", 24)
                put("cv", 0)
                put("tmeLoginType", 2)
            })
            put("req", JSONObject().apply {
                put("module", "QQConnectLogin.LoginServer")
                put("method", "QQLogin")
                put("param", JSONObject().put("code", code))
            })
        }
        httpClient.newCall(
            Request.Builder().url(MUSICU_URL)
                .header("User-Agent", DESKTOP_UA)
                .header("Origin", "https://y.qq.com")
                .header("Referer", "https://y.qq.com/")
                .header("Cookie", cookieHeader(cookieMap))
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build(),
        ).execute().use { resp ->
            absorbSetCookies(resp.headers("Set-Cookie"), cookieMap)
            val raw = resp.body?.string().orEmpty()
            logStep("QQLogin HTTP ${resp.code} body=$raw".take(600))
            val json = JSONObject(raw)
            val globalCode = json.optInt("code", -1)
            val reply = json.optJSONObject("req") ?: json.optJSONObject("req_0")
            if (globalCode != 0 || reply == null) {
                throw IllegalStateException("musicu HTTP ${resp.code} 全局 code=$globalCode body=${raw.take(150)}")
            }
            val bizCode = reply.optInt("code", -1)
            val data = reply.optJSONObject("data")
            if (bizCode != 0 || data == null) {
                val errMsg = data?.optString("errMsg", "") ?: ""
                throw IllegalStateException("QQLogin 业务码=$bizCode $errMsg")
            }
            fun field(vararg names: String): String {
                for (n in names) {
                    val v = data.opt(n)
                    if (v != null && v != JSONObject.NULL) {
                        val s = v.toString()
                        if (s.isNotBlank() && s != "null" && s != "0") return s
                    }
                }
                return ""
            }
            val musickey = field("musickey", "musicKey", "music_key")
            val musicid = field("str_musicid", "musicid", "uin", "str_uin").filter(Char::isDigit)
            if (musickey.isBlank() || musicid.isBlank()) {
                val keys = data.keys().asSequence().joinToString(",")
                throw IllegalStateException("返回缺少 musickey/uin（字段: $keys）")
            }

            val out = linkedMapOf<String, String>()
            out["uin"] = "o$musicid"
            out["qqmusic_uin"] = musicid
            out["qm_keyst"] = musickey
            out["qqmusic_key"] = musickey
            out["tmeLoginType"] = "2"
            cookieMap["p_skey"]?.takeIf { it.isNotBlank() }?.let { out["p_skey"] = it }
            cookieMap["skey"]?.takeIf { it.isNotBlank() }?.let { out["skey"] = it }
            val euin = field("encryptUin", "euin", "encrypt_uin")
            if (euin.isNotBlank()) out["euin"] = euin
            val rt = field("refresh_token", "refreshToken")
            if (rt.isNotBlank()) out["refresh_token"] = rt
            val rk = field("refresh_key", "refreshKey")
            if (rk.isNotBlank()) out["refresh_key"] = rk
            return out
        }
    }

    private fun cookieHeader(map: Map<String, String>): String =
        map.entries.filter { it.value.isNotEmpty() }
            .joinToString("; ") { "${it.key}=${it.value}" }

    private fun absorbSetCookies(lines: List<String>, into: MutableMap<String, String>) {
        for (line in lines) {
            val first = line.substringBefore(';')
            val idx = first.indexOf('=')
            if (idx > 0) {
                val key = first.substring(0, idx).trim()
                val value = first.substring(idx + 1).trim()
                if (value.isEmpty() || value == "deleted") into.remove(key) else into[key] = value
            }
        }
    }

    private fun hash33(s: String, h0: Int): Int {
        var h = h0
        for (c in s) h = (h shl 5) + h + c.code
        return h and 0x7fffffff
    }

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
