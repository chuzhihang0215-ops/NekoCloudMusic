package top.aryun.cloudmusic.core.net

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * QQ 音乐网页 OAuth 调起手机 QQ 一键登录（ptlogin wtloginmqq 桥）。
 *
 * 流程：
 * 1. WebView（手机 UA）打开 display=mobile 的 QQ 互联授权页（client_id=100497308，跳转 y.qq.com 官方回调），
 *    页面渲染「一键登录」按钮，点击后页面发起 `wtloginmqq://ptlogin/qlogin?p=<jump>&schemacallback=...`。
 * 2. WebView 拦截该 scheme：把 `schemacallback` 改成本应用自定义深链 `nekocloudmusic://qqlogin/`，
 *    用外部 Intent 调起手机 QQ（TIM 兜底），QQ 内弹出授权确认页，用户点「同意」即可，不用截图扫码。
 * 3. QQ 完成授权后通过自定义深链把 jump 地址（带 clientuin/clientkey）回传给本应用：
 *    MainActivity 解析出目标 https URL 投递到 [pendingTarget]，原 WebView 接着 loadUrl(target) 走完
 *    `.qq.com` 票据 → `graph.qq.com` OAuth code → `y.qq.com/portal/wx_redirect.html` 换 `qm_keyst` 全流程，
 *    Cookie 落在本应用 WebView 的 CookieManager 里，由现有轮询自动落盘。
 *  - 若页面走的是 `qrcode=` 授权模式，QQ 直接给对应 qrsig 盖章，WebView 内的 ptqrlogin 轮询自己完成登录，
 *    QQ 返回 `schemacallback` 只负责把用户带回 App（无目标 URL，也不影响登录）。
 */
object QqLoginBridge {
    private const val CALLBACK_SCHEME = "nekocloudmusic"
    private const val CALLBACK_HOST = "qqlogin"
    const val SCHEME_CALLBACK_PREFIX = "nekocloudmusic://qqlogin/"

    private const val QQ_CLIENT_ID = "100497308"
    private const val QQ_REDIRECT_URI =
        "https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https://y.qq.com/"

    private val qqPackages = listOf("com.tencent.mobileqq", "com.tencent.tim")

    /** QQ 授权完成后回传给前台 WebView 的 https 跳转地址（消费后置空）。 */
    val pendingTarget = MutableStateFlow<String?>(null)

    fun consumeTarget() {
        pendingTarget.value = null
    }

    fun randomState(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** QQ 音乐官方 Web OAuth 手机端授权地址（页面会自动跳到手机 ptlogin 登录页并显示一键登录）。 */
    fun buildMobileAuthorizeUrl(state: String): String {
        val redirect = Uri.encode(QQ_REDIRECT_URI)
        return "https://graph.qq.com/oauth2.0/authorize" +
            "?which=Login&display=mobile&response_type=code" +
            "&client_id=$QQ_CLIENT_ID" +
            "&redirect_uri=$redirect" +
            "&scope=" + Uri.encode("get_user_info,get_app_friends") +
            "&state=$state"
    }

    /**
     * 直接构造 wtloginmqq 一键登录 URL（不依赖网页里会被 openlogin_data 卡住的 doOneKey）。
     * 手机 QQ 收到 p（jump 地址）后会自动拼上 clientuin/clientkey 完成票据跳转。
     */
    fun buildDirectQloginUrl(): String {
        val u1 = Uri.encode("https://graph.qq.com/oauth2.0/login_jump")
        val p = "https://ssl.ptlogin2.qq.com/jump" +
            "?u1=$u1&pt_report=1&pt_aid=716027609&daid=383&style=35&pt_3rd_aid=100497308"
        return "wtloginmqq://ptlogin/qlogin?p=" + Uri.encode(p) +
            "&schemacallback=" + Uri.encode(SCHEME_CALLBACK_PREFIX)
    }

    /** MainActivity 收到深链 Intent 时调用：解析 QQ 回跳目标并交给 WebView。 */
    fun handleIntent(intent: Intent?) {
        val raw = intent?.dataString ?: return
        val uri = intent.data ?: return
        if (!uri.scheme.equals(CALLBACK_SCHEME, ignoreCase = true) ||
            !uri.host.equals(CALLBACK_HOST, ignoreCase = true)
        ) return

        // 兼容 QQ 几种回拼方式：schemeCallback + 编码后的URL / 原始URL / 去掉 https:// 的URL
        val marker = SCHEME_CALLBACK_PREFIX
        val tail = when {
            raw.startsWith(marker) -> raw.substring(marker.length)
            raw.startsWith("nekocloudmusic://qqlogin") ->
                raw.removePrefix("nekocloudmusic://qqlogin").trimStart('/')
            else -> ""
        }
        val rawQueryUrl = runCatching { uri.getQueryParameter("url") }.getOrNull()
        val candidate = when {
            tail.startsWith("http%3A%2F%2F", ignoreCase = true) ||
                tail.startsWith("https%3A%2F%2F", ignoreCase = true) -> Uri.decode(tail)
            tail.startsWith("https://", ignoreCase = true) || tail.startsWith("http://", ignoreCase = true) -> tail
            tail.isNotEmpty() -> "https://" + tail
            !rawQueryUrl.isNullOrBlank() -> rawQueryUrl
            else -> null
        }
        val cleaned = candidate?.substringBefore("#")?.takeIf { it.isNotBlank() } ?: return
        val parsed = runCatching { Uri.parse(cleaned) }.getOrNull() ?: return
        val host = parsed.host?.lowercase().orEmpty()
        val validHost = host == "qq.com" || host.endsWith(".qq.com")
        val scheme = parsed.scheme?.lowercase()
        if (!validHost || (scheme != "https" && scheme != "http")) return
        val httpsUrl = if (scheme == "http") "https://${parsed.authority}${parsed.path.orEmpty()}" +
            (parsed.encodedQuery?.let { "?$it" } ?: "") else cleaned
        pendingTarget.value = httpsUrl
    }

    /**
     * WebView 内遇到非 http(s) scheme 时调用：wtloginmqq 一键登录会改写 schemacallback 后外部调起 QQ，
     * 其它 scheme 按标准外部 Intent 尝试打开。返回 false 表示没能拉起任何应用。
     */
    fun launchExternalScheme(context: Context, url: String): Boolean {
        val lower = url.lowercase()
        return when {
            lower.startsWith("wtloginmqq://ptlogin/qlogin") ||
                lower.startsWith("wtloginmqq2://ptlogin/qlogin") -> {
                val rebuilt = rewriteQloginCallback(url)
                launchQqPackage(context, rebuilt)
            }
            lower.startsWith("intent:") -> {
                runCatching {
                    val intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                    intent.addCategory(Intent.CATEGORY_BROWSABLE)
                    intent.component = null
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
            }
            else -> {
                // mqqapi://、tencent...:// 等：交给系统（优先手机 QQ）
                if (launchWithPackageFallback(context, url)) return true
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    true
                }.getOrDefault(false)
            }
        }
    }

    private fun rewriteQloginCallback(url: String): String {
        val parsed = runCatching { Uri.parse(url) }.getOrNull()
        if (parsed == null) return url
        val p = runCatching { parsed.getQueryParameter("p") }.getOrNull()
        val qrcode = runCatching { parsed.getQueryParameter("qrcode") }.getOrNull()
        val parts = mutableListOf<String>()
        if (!p.isNullOrEmpty()) parts += "p=" + Uri.encode(p)
        if (!qrcode.isNullOrEmpty()) parts += "qrcode=" + Uri.encode(qrcode)
        if (p.isNullOrEmpty() && qrcode.isNullOrEmpty()) return url
        parts += "encode_jump_url=1"
        parts += "replace_https=0"
        parts += "schemacallback=" + Uri.encode(SCHEME_CALLBACK_PREFIX)
        return "wtloginmqq://ptlogin/qlogin?" + parts.joinToString("&")
    }

    private fun isPackageInstalled(context: Context, pkg: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    }.getOrDefault(false)

    private fun launchQqPackage(context: Context, launchUri: String): Boolean {
        for (pkg in qqPackages) {
            if (!isPackageInstalled(context, pkg)) continue
            val ok = runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(launchUri)).apply {
                        setPackage(pkg)
                        addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    },
                )
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        // 包可见性或特定 intent-filter 兜底：不指定包名再试一次（系统匹配到 QQ 就会拉起）
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(launchUri)))
            true
        }.getOrDefault(false)
    }

    private fun launchWithPackageFallback(context: Context, url: String): Boolean {
        for (pkg in qqPackages) {
            if (!isPackageInstalled(context, pkg)) continue
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg),
                )
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: Exception) {
            }
        }
        return false
    }
}
