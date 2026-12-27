package top.aryun.cloudmusic.core.net

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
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
    private const val CALLBACK_HOST = "qqlogin"
    private const val CALLBACK_PREFIX = "nekocloudmusic://qqlogin/"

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

    private val qqPackages = listOf("com.tencent.mobileqq", "com.tencent.tim")

    private val httpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null

    /** 一键登录进度文案（UI 直接收集展示）。 */
    val statusText = MutableStateFlow("")

    /** 自增计数器：每次登录成功 +1，登录页据此自动返回上一页。 */
    val successTick = MutableStateFlow(0)

    /** MainActivity 收到可能的回跳深链时仅把 App 带回前台即可，登录由后台轮询完成。 */
    fun handleIntent(intent: android.content.Intent?) {
        val data = intent?.data ?: return
        if (data.scheme.equals(CALLBACK_SCHEME, ignoreCase = true) &&
            data.host.equals(CALLBACK_HOST, ignoreCase = true)
        ) {
            // qrcode 模式登录在后台轮询里完成；收到深链不做任何跳转，避免干扰。
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    /** 开始一次一键登录：生成新二维码票据、拉起手机 QQ、后台轮询直到成功/失败/超时。 */
    fun startOneTapLogin(context: Context) {
        stopPolling()
        val appContext = context.applicationContext
        pollJob = bridgeScope.launch {
            try {
                statusText.value = "正在获取 QQ 登录票据…"
                val cookieMap = linkedMapOf<String, String>()
                val (qrText, qrsig) = fetchQrChallenge(cookieMap)
                    ?: run {
                        statusText.value = "获取二维码票据失败，请点「一键登录」重试"
                        return@launch
                    }
                cookieMap["qrsig"] = qrsig

                statusText.value = "正在拉起手机 QQ 授权确认页…"
                val schemeUrl = "wtloginmqq://ptlogin/qlogin" +
                    "?qrcode=" + Uri.encode(qrText) +
                    "&schemacallback=" + Uri.encode(CALLBACK_PREFIX)
                if (!launchQq(appContext, schemeUrl)) {
                    statusText.value = "未检测到手机 QQ 或拉起失败，请确认已安装 QQ，或使用下方网页登录"
                    return@launch
                }
                statusText.value = "已调起手机 QQ，请在 QQ 中点击「确认登录」…"
                pollQrLogin(cookieMap)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (statusText.value != "登录成功，正在返回…") {
                    statusText.value = "QQ 一键登录中断：${e.message ?: "网络异常"}（可重试或用下方网页登录）"
                }
            }
        }
    }

    private fun fetchQrChallenge(cookieMap: MutableMap<String, String>): Pair<String, String>? {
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
            val qrText = decodeQrText(bytes) ?: return null
            val qrsig = cookieMap["qrsig"].orEmpty()
            if (qrsig.isEmpty() || !qrText.contains("?k=")) return null
            return qrText to qrsig
        }
    }

    private fun decodeQrText(bytes: ByteArray): String? {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return try {
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val source = RGBLuminanceSource(w, h, pixels)
            val hints = mapOf(DecodeHintType.TRY_HARDER to true)
            runCatching {
                QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), hints).text
            }.getOrElse {
                QRCodeReader().decode(BinaryBitmap(GlobalHistogramBinarizer(source)), hints).text
            }
        } catch (_: Exception) {
            null
        } finally {
            bitmap.recycle()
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
            val m = Regex("""ptuiCB\('([^']*)','([^']*)','([^']*)'""").find(body)
            if (m == null) {
                delay(1800)
                continue
            }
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
                    val cookies = completeSignIn(cookieMap, checkSigUrl)
                    if (cookies != null) {
                        AppGraph.store.saveCookies(Source.QQ, cookies)
                        val uinDigits = cookies["uin"].orEmpty().filter(Char::isDigit)
                        if (uinDigits.isNotEmpty()) {
                            AppGraph.store.saveDisplayName(Source.QQ, "QQ $uinDigits")
                        }
                        statusText.value = "登录成功，正在返回…"
                        withContext(Dispatchers.Main) {
                            successTick.value = successTick.value + 1
                        }
                    } else {
                        statusText.value = "QQ 授权成功但换取音乐 Cookie 失败，请重试或使用网页登录"
                    }
                    return
                }
                else -> Unit
            }
            delay(1800)
        }
        if (statusText.value.startsWith("已调起") || statusText.value.startsWith("QQ 已识别")) {
            statusText.value = "等待 QQ 确认超时，请重新点击「QQ 一键登录」"
        }
    }

    /** check_sig 拿 p_skey → graph OAuth authorize 拿 code → musicu QQLogin 换 musickey。 */
    private suspend fun completeSignIn(
        cookieMap: MutableMap<String, String>,
        checkSigUrl: String,
    ): Map<String, String>? = withContext(Dispatchers.IO) {
        runCatching {
            // 1. check_sig：建立 .qq.com 下的 skey / p_skey
            val parsed = Uri.parse(checkSigUrl)
            if (parsed.scheme != "https" || !parsed.host.orEmpty().endsWith(".qq.com")) {
                return@runCatching null
            }
            httpClient.newCall(
                Request.Builder().url(checkSigUrl)
                    .header("User-Agent", DESKTOP_UA)
                    .header("Referer", "https://xui.ptlogin2.qq.com/")
                    .header("Cookie", cookieHeader(cookieMap))
                    .build(),
            ).execute().use { resp ->
                absorbSetCookies(resp.headers("Set-Cookie"), cookieMap)
            }
            val pSkey = cookieMap["p_skey"].orEmpty()
            if (pSkey.isEmpty()) return@runCatching null

            // 2. OAuth authorize 换 code（带登录 Cookie，禁止自动跟随重定向以拿 Location）
            val state = randomHex(16)
            val scopeEnc = URLEncoder.encode(SCOPE, "UTF-8")
            val redirectEnc = URLEncoder.encode(REDIRECT_URI, "UTF-8")
            val showUrl = "https://graph.qq.com/oauth2.0/show" +
                "?which=Login&display=pc&response_type=code&client_id=$CLIENT_ID" +
                "&redirect_uri=$redirectEnc&scope=$scopeEnc&state=$state"
            httpClient.newCall(
                Request.Builder().url(showUrl)
                    .header("User-Agent", DESKTOP_UA)
                    .header("Referer", "https://graph.qq.com/")
                    .header("Cookie", cookieHeader(cookieMap))
                    .build(),
            ).execute().use { resp ->
                absorbSetCookies(resp.headers("Set-Cookie"), cookieMap)
            }

            val form = FormBody.Builder()
                .add("response_type", "code")
                .add("client_id", CLIENT_ID)
                .add("redirect_uri", REDIRECT_URI)
                .add("scope", SCOPE)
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
            val locationOrBody = httpClient.newCall(
                Request.Builder().url("https://graph.qq.com/oauth2.0/authorize")
                    .header("User-Agent", DESKTOP_UA)
                    .header("Referer", "https://graph.qq.com/")
                    .header("Origin", "https://graph.qq.com")
                    .header("Cookie", cookieHeader(cookieMap))
                    .post(form)
                    .build(),
            ).execute().use { resp ->
                absorbSetCookies(resp.headers("Set-Cookie"), cookieMap)
                resp.header("Location").orEmpty() + "\n" + resp.body?.string().orEmpty()
            }
            val code = Regex("""[?&]code=([^&\s]+)""").find(locationOrBody)?.groupValues?.get(1)
                ?.let { android.net.Uri.decode(it) }
                ?: return@runCatching null

            // 3. 用 OAuth code 换 QQ 音乐 musickey
            val payload = JSONObject().apply {
                put("comm", JSONObject().apply {
                    put("g_tk", 5381)
                    put("platform", "yqq")
                    put("ct", 24)
                    put("cv", 0)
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
                val json = JSONObject(raw)
                if (json.optInt("code", -1) != 0) return@runCatching null
                val reply = json.optJSONObject("req") ?: json.optJSONObject("req_0")
                    ?: return@runCatching null
                if (reply.optInt("code", -1) != 0) return@runCatching null
                val data = reply.optJSONObject("data") ?: return@runCatching null
                val musickey = data.optString("musickey", "")
                val musicid = data.optString("str_musicid", "").ifBlank {
                    data.optString("musicid", "").ifBlank { data.optString("uin", "") }
                }.filter(Char::isDigit)
                if (musickey.isBlank() || musicid.isBlank() || musicid == "0") return@runCatching null

                val out = linkedMapOf<String, String>()
                out["uin"] = "o$musicid"
                out["qqmusic_uin"] = musicid
                out["qm_keyst"] = musickey
                out["qqmusic_key"] = musickey
                out["tmeLoginType"] = "2"
                cookieMap["p_skey"]?.takeIf { it.isNotBlank() }?.let { out["p_skey"] = it }
                val euin = data.optString("encryptUin", "").ifBlank { data.optString("euin", "") }
                if (euin.isNotBlank()) out["euin"] = euin
                out
            }
        }.getOrNull()
    }

    private fun launchQq(context: Context, schemeUrl: String): Boolean {
        for (pkg in qqPackages) {
            val ok = runCatching {
                context.startActivity(
                    android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(schemeUrl))
                        .setPackage(pkg)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return runCatching {
            context.startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(schemeUrl))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        }.getOrDefault(false)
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
