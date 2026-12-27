package top.aryun.cloudmusic.core.net

import android.content.Context
import android.net.Uri
import java.security.SecureRandom
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import top.aryun.cloudmusic.core.AppGraph
import top.aryun.cloudmusic.core.model.Source

/**
 * QQ 官方扫码登录（一键存码到相册并拉起本机 QQ 扫一扫）：
 * 扫码在 QQ 内走真实扫一扫确认流程，成功后 App 后台原生轮询 `ptqrlogin` 拿到 `check_sig` 地址，
 * 用【按 Domain 隔离】的 Cookie Jar 跟随 `check_sig` → `login_jump` 跳转收集 `.qq.com` 的 `p_skey`，
 * 再换 OAuth `code` 与 `musickey` 落盘到 SessionStore。
 */
object QqLoginBridge {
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

    val qrPng = MutableStateFlow<ByteArray?>(null)
    val statusText = MutableStateFlow("")
    val successTick = MutableStateFlow(0)

    @Volatile
    private var currentPng: ByteArray? = null

    @Volatile
    private var traceFile: java.io.File? = null

    private fun trace(line: String) {
        android.util.Log.w("QqLogin", line)
        runCatching {
            traceFile?.appendText(System.currentTimeMillis().toString().takeLast(6) + " " + line + "\n")
        }
    }

    fun handleIntent(intent: android.content.Intent?) {
        // 深链仅用于唤起前台，扫码结果由原生轮询消费。
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    /** 简易 RFC6265 Cookie Jar：按 name+domain+path 区分，子域名的删除不会误删父域 .qq.com 的有效 Cookie。 */
    private class JarCookie(
        val name: String,
        val value: String,
        val domain: String,
        val hostOnly: Boolean,
        val path: String,
    )

    private class DomainCookieJar {
        private val cookies = LinkedHashMap<String, JarCookie>()

        @Synchronized
        fun absorb(headers: List<String>, requestHost: String) {
            for (header in headers) {
                val parts = header.split(';')
                val first = parts[0]
                val eq = first.indexOf('=')
                if (eq <= 0) continue
                val name = first.substring(0, eq).trim()
                val value = first.substring(eq + 1).trim()
                if (name.isEmpty()) continue

                var domain = requestHost.lowercase()
                var hostOnly = true
                var path = "/"
                var maxAgeZero = false
                for (attr in parts.drop(1)) {
                    val a = attr.trim()
                    val aeq = a.indexOf('=')
                    val key = (if (aeq > 0) a.substring(0, aeq) else a).trim().lowercase()
                    val av = if (aeq > 0) a.substring(aeq + 1).trim() else ""
                    when (key) {
                        "domain" -> {
                            if (av.isNotBlank()) {
                                domain = av.removePrefix(".").lowercase()
                                hostOnly = false
                            }
                        }
                        "path" -> if (av.isNotBlank()) path = av
                        "max-age" -> if (av.trim().toLongOrNull() == 0L) maxAgeZero = true
                    }
                }
                val mapKey = "$name|$domain|$path"
                val lowerVal = value.lowercase()
                if (maxAgeZero || value.isEmpty() || lowerVal == "deleted") {
                    cookies.remove(mapKey)
                } else {
                    cookies[mapKey] = JarCookie(name, value, domain, hostOnly, path)
                }
            }
        }

        @Synchronized
        fun headerFor(url: String): String {
            val uri = Uri.parse(url)
            val host = uri.host.orEmpty().lowercase()
            val reqPath = uri.path.orEmpty().ifBlank { "/" }
            val matched = cookies.values.filter { c ->
                val domainOk = if (c.hostOnly) host == c.domain else (host == c.domain || host.endsWith("." + c.domain))
                val pathOk = reqPath.startsWith(c.path.trimEnd('/').ifEmpty { "/" }) || c.path == "/"
                domainOk && pathOk
            }
            // 同名不同域时按更长（更精确）的 domain 排前面
            return matched.sortedByDescending { it.domain.length }
                .joinToString("; ") { "${it.name}=${it.value}" }
        }

        @Synchronized
        fun getValue(name: String, preferDomain: String = ""): String {
            val list = cookies.values.filter { it.name == name }
            val exact = list.filter { preferDomain.isNotBlank() && (it.domain == preferDomain.removePrefix(".") || preferDomain.removePrefix(".").endsWith("." + it.domain)) }
            return (exact.firstOrNull() ?: list.sortedByDescending { it.domain.length }.firstOrNull())?.value.orEmpty()
        }

        @Synchronized
        fun names(): String = cookies.values.map { "${it.name}@${it.domain}" }.distinct().joinToString(",")

        @Synchronized
        fun putManual(name: String, value: String, domain: String) {
            val d = domain.removePrefix(".").lowercase()
            cookies["$name|$d|/"] = JarCookie(name, value, d, false, "/")
        }

    }

    fun prepareQrLogin(context: Context) {
        stopPolling()
        pollJob = bridgeScope.launch {
            val appContext = context.applicationContext
            traceFile = java.io.File(appContext.filesDir, "qq_login_trace.txt")
            runCatching { traceFile?.writeText("=== new attempt ===\n") }
            qrPng.value = null
            statusText.value = "正在生成登录二维码…"
            try {
                val jar = DomainCookieJar()
                val pngBytes = fetchQrPng(jar)
                val qrsig = jar.getValue("qrsig")
                if (pngBytes == null || qrsig.isEmpty()) {
                    statusText.value = "二维码加载失败，请点「刷新二维码」重试"
                    return@launch
                }
                currentPng = pngBytes
                qrPng.value = pngBytes
                statusText.value = "请用手机 QQ 扫一扫下方二维码（同手机可点上方按钮直达扫一扫）"
                pollQrLogin(appContext, jar)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                statusText.value = "网络异常：${e.message ?: "连接失败"}，请点击「刷新二维码」"
            }
        }
    }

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

    private fun fetchQrPng(jar: DomainCookieJar): ByteArray? {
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
            jar.absorb(resp.headers("Set-Cookie"), "ssl.ptlogin2.qq.com")
            val bytes = resp.body?.bytes() ?: return null
            return if (bytes.isNotEmpty()) bytes else null
        }
    }

    private suspend fun pollQrLogin(appContext: Context, jar: DomainCookieJar) {
        val deadline = System.currentTimeMillis() + 180_000L
        while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
            val params = linkedMapOf(
                "u1" to S_URL,
                "ptqrtoken" to hash33(jar.getValue("qrsig"), 0).toString(),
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
            val pollUrl = "https://ssl.ptlogin2.qq.com/ptqrlogin?$query"
            val body = httpClient.newCall(
                Request.Builder().url(pollUrl)
                    .header("User-Agent", DESKTOP_UA)
                    .header("Referer", "https://xui.ptlogin2.qq.com/")
                    .header("Cookie", jar.headerFor(pollUrl))
                    .build(),
            ).execute().use { resp ->
                jar.absorb(resp.headers("Set-Cookie"), "ssl.ptlogin2.qq.com")
                resp.body?.string().orEmpty()
            }
            val args = extractQuoted(body)
            if (args.isEmpty() || !body.startsWith("ptuiCB")) {
                trace("poll non-cb: " + body.take(100))
                delay(1800)
                continue
            }
            val serverMsg = args.getOrElse(4) { "" }
            trace("poll status=" + args[0] + " msg=" + serverMsg)
            when (val code = args[0]) {
                "66" -> Unit
                "67" -> statusText.value = "已扫码，请在手机 QQ 上点击「确认登录」…"
                "65" -> {
                    statusText.value = "二维码已过期，请点击「刷新二维码」重新扫码"
                    return
                }
                "68" -> {
                    statusText.value = "已取消扫码授权，请点击「刷新二维码」重试"
                    return
                }
                "0" -> {
                    val checkSigUrl = args.getOrElse(2) { "" }
                    statusText.value = "QQ 已确认，正在换取 QQ 音乐登录态…"
                    trace("ptqrlogin success, checkSigUrl=" + shortUrl(checkSigUrl))
                    val result = completeSignIn(jar, checkSigUrl)
                    result.onSuccess { cookies ->
                        AppGraph.store.saveCookies(Source.QQ, cookies)
                        val uinDigits = cookies["uin"].orEmpty().filter(Char::isDigit)
                        if (uinDigits.isNotEmpty()) {
                            AppGraph.store.saveDisplayName(Source.QQ, "QQ $uinDigits")
                        }
                        statusText.value = "登录成功！正在切回本 App…"
                        bridgeScope.launch(Dispatchers.Main) {
                            successTick.value = successTick.value + 1
                        }
                    }.onFailure { err ->
                        val msg = err.message ?: "未知错误"
                        trace("completeSignIn FAILED: " + msg)
                        statusText.value = "换取音乐 Cookie 失败：$msg"
                    }
                    return
                }
                else -> {
                    statusText.value = "QQ 提示：$serverMsg（$code）"
                    if (code != "69") return
                }
            }
            delay(1800)
        }
        statusText.value = "等待扫码超时，请点击「刷新二维码」重新获取"
    }

    private fun extractQuoted(text: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            if (text[i] == '\'') {
                i++
                val sb = StringBuilder()
                while (i < text.length) {
                    val ch = text[i]
                    if (ch == '\\') {
                        if (i + 1 < text.length) sb.append(text[i + 1])
                        i += 2
                    } else if (ch == '\'') {
                        i++
                        break
                    } else {
                        sb.append(ch)
                        i++
                    }
                }
                out.add(sb.toString())
            } else {
                i++
            }
        }
        return out
    }

    private fun shortUrl(url: String): String {
        val u = runCatching { Uri.parse(url) }.getOrNull() ?: return url.take(60)
        val queryKeys = u.queryParameterNames.joinToString(",")
        return "${u.scheme}://${u.host}${u.path}" + if (queryKeys.isNotEmpty()) " [q:$queryKeys]" else ""
    }

    private fun extractCodeSafe(text: String): String? {
        val m = Regex("""[?&]code=([A-Za-z0-9_%~-]{6,})""").find(text)
            ?: Regex(""""code"\s*:\s*"([^"]{6,})"""").find(text)
            ?: return null
        return m.groupValues[1]
    }

    /** 从 HTML 隐藏 input 或表单里解析 authorize 提交内容。 */
    private fun parseInputsFromHtml(html: String): List<Pair<String, String>> {
        val list = mutableListOf<Pair<String, String>>()
        val inputRe = Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE)
        for (m in inputRe.findAll(html)) {
            val tag = m.value
            val name = Regex("""name\s*=\s*['"]([^'"]+)['"]""").find(tag)?.groupValues?.get(1) ?: continue
            val value = Regex("""value\s*=\s*['"]([^'"]*)['"]""").find(tag)?.groupValues?.get(1) ?: ""
            list.add(name to value)
        }
        return list
    }

    private suspend fun completeSignIn(
        jar: DomainCookieJar,
        rawCheckSigUrl: String,
    ): Result<Map<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            var currentUrl = rawCheckSigUrl.replace("""\/""", "/").trim()
            if (currentUrl.isBlank()) throw IllegalStateException("回调地址为空")

            var hops = 0
            while (hops < 12 && currentUrl.startsWith("http")) {
                hops++
                val h = Uri.parse(currentUrl).host.orEmpty().lowercase()
                if (h != "qq.com" && !h.endsWith(".qq.com")) break

                val reqUrl = currentUrl
                val triple = httpClient.newCall(
                    Request.Builder().url(reqUrl)
                        .header("User-Agent", DESKTOP_UA)
                        .header("Referer", if (h.contains("ptlogin2")) "https://xui.ptlogin2.qq.com/" else "https://graph.qq.com/")
                        .header("Cookie", jar.headerFor(reqUrl))
                        .build(),
                ).execute().use { resp ->
                    val setC = resp.headers("Set-Cookie")
                    jar.absorb(setC, h)
                    val loc = resp.header("Location").orEmpty()
                    val bodyText = resp.body?.string().orEmpty()
                    trace("hop$hops HTTP " + resp.code + " host=" + h + " hasPSkey=" + jar.getValue("p_skey").isNotEmpty() +
                        " locHost=" + (if (loc.isNotBlank()) Uri.parse(loc).host else ""))
                    Triple(loc, bodyText, setC.size)
                }

                val loc = triple.first
                val bodyText = triple.second
                extractCodeSafe(loc)?.let { code ->
                    return@runCatching exchangeMusicKey(jar, code)
                }
                extractCodeSafe(bodyText)?.let { code ->
                    return@runCatching exchangeMusicKey(jar, code)
                }

                // 已经拿到 p_skey：不必继续跟到 y.qq.com 页面，直接去换 OAuth code 更快更稳
                if (jar.getValue("p_skey").isNotEmpty()) {
                    trace("p_skey ready at hop $hops, proceed to authorize")
                    break
                }

                var nextUrl: String? = null
                var formPost: FormBody? = null
                if (loc.isNotBlank()) {
                    nextUrl = runCatching { reqUrl.toHttpUrlOrNull()?.resolve(loc)?.toString() }.getOrNull()
                } else {
                    // login_jump 常见的是自动提交表单 POST 到 oauth2.0/authorize
                    val action = Regex("""<form[^>]*action\s*=\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
                        .find(bodyText)?.groupValues?.get(1)
                    if (!action.isNullOrBlank()) {
                        val resolved = reqUrl.toHttpUrlOrNull()?.resolve(action)?.toString()
                        if (resolved != null) {
                            val fb = FormBody.Builder()
                            val inputs = parseInputsFromHtml(bodyText)
                            inputs.forEach { (k, v) -> fb.add(k, v) }
                            trace("hop$hops found form action=" + resolved + " inputCount=" + inputs.size)
                            formPost = fb.build()
                            nextUrl = resolved
                        }
                    }
                }

                if (nextUrl.isNullOrBlank()) break
                currentUrl = nextUrl

                if (formPost != null && jar.getValue("p_skey").isNotEmpty()) {
                    break
                }
                if (formPost != null) {
                    val formUrl = nextUrl
                    val loc2 = httpClient.newCall(
                        Request.Builder().url(formUrl)
                            .header("User-Agent", DESKTOP_UA)
                            .header("Referer", "https://graph.qq.com/")
                            .header("Cookie", jar.headerFor(formUrl))
                            .post(formPost)
                            .build(),
                    ).execute().use { resp ->
                        jar.absorb(resp.headers("Set-Cookie"), Uri.parse(formUrl).host.orEmpty())
                        val l = resp.header("Location").orEmpty()
                        trace("form hop HTTP " + resp.code + " hasPSkey=" + jar.getValue("p_skey").isNotEmpty() + " loc=" + shortUrl(l))
                        extractCodeSafe(l)?.let { code ->
                            return@runCatching exchangeMusicKey(jar, code)
                        }
                        l
                    }
                    if (loc2.isNotBlank()) currentUrl = loc2 else break
                }
            }

            val pSkey = jar.getValue("p_skey", ".qq.com").ifBlank { jar.getValue("p_skey") }
            trace("authorize stage: hasPSkey=" + pSkey.isNotBlank() + " jar=" + jar.names())
            if (pSkey.isBlank()) throw IllegalStateException("票据跳转后未获取到 p_skey")
            if (jar.getValue("uin").isBlank()) {
                val puin = jar.getValue("p_uin").ifBlank { jar.getValue("pt2gguin") }
                if (puin.isNotBlank()) jar.putManual("uin", puin, ".qq.com")
            }

            val form = FormBody.Builder()
                .add("response_type", "code")
                .add("client_id", CLIENT_ID)
                .add("redirect_uri", REDIRECT_URI)
                .add("scope", SCOPE)
                .add("state", "state")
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
            for (isPost in listOf(true, false)) {
                val url = if (isPost) {
                    "https://graph.qq.com/oauth2.0/authorize"
                } else {
                    "https://graph.qq.com/oauth2.0/authorize?response_type=code&client_id=$CLIENT_ID" +
                        "&redirect_uri=" + URLEncoder.encode(REDIRECT_URI, "UTF-8") +
                        "&scope=" + URLEncoder.encode(SCOPE, "UTF-8") + "&state=state"
                }
                val builder = Request.Builder().url(url)
                    .header("User-Agent", DESKTOP_UA)
                    .header("Referer", "https://graph.qq.com/")
                    .header("Origin", "https://graph.qq.com")
                    .header("Cookie", jar.headerFor(url))
                if (isPost) builder.post(form)

                httpClient.newCall(builder.build()).execute().use { resp ->
                    jar.absorb(resp.headers("Set-Cookie"), "graph.qq.com")
                    val loc = resp.header("Location").orEmpty()
                    val bodyText = if (loc.isBlank()) resp.body?.string().orEmpty() else ""
                    authCode = extractCodeSafe(loc) ?: extractCodeSafe(bodyText)
                    trace("authorize " + (if (isPost) "POST" else "GET") + " HTTP " + resp.code + " hasCode=" + (authCode != null))
                    if (!authCode.isNullOrBlank()) return@use
                }
                if (!authCode.isNullOrBlank()) break
            }

            if (authCode.isNullOrBlank()) throw IllegalStateException("OAuth authorize 未返回 code")
            exchangeMusicKey(jar, authCode!!)
        }
    }

    private fun exchangeMusicKey(jar: DomainCookieJar, code: String): Map<String, String> {
        val payload = JSONObject().apply {
            put("comm", JSONObject().apply {
                put("g_tk", 5381)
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
                .header("Cookie", jar.headerFor(MUSICU_URL))
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build(),
        ).execute().use { resp ->
            jar.absorb(resp.headers("Set-Cookie"), "u.y.qq.com")
            val raw = resp.body?.string().orEmpty()
            trace("QQLogin HTTP " + resp.code + " head=" + raw.take(200))
            val json = JSONObject(raw)
            val globalCode = json.optInt("code", -1)
            val reply = json.optJSONObject("req") ?: json.optJSONObject("req_0")
            if (globalCode != 0 || reply == null) {
                throw IllegalStateException("musicu 返回异常 code=$globalCode")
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
                throw IllegalStateException("登录响应缺少 musickey/uin")
            }

            val out = linkedMapOf<String, String>()
            out["uin"] = "o$musicid"
            out["qqmusic_uin"] = musicid
            out["qm_keyst"] = musickey
            out["qqmusic_key"] = musickey
            out["tmeLoginType"] = "2"
            jar.getValue("p_skey", ".qq.com").takeIf { it.isNotBlank() }?.let { out["p_skey"] = it }
            jar.getValue("skey", ".qq.com").takeIf { it.isNotBlank() }?.let { out["skey"] = it }
            val euin = field("encryptUin", "euin", "encrypt_uin")
            if (euin.isNotBlank()) out["euin"] = euin
            return out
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
