package top.aryun.cloudmusic.core.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import top.aryun.cloudmusic.BuildConfig
import top.aryun.cloudmusic.core.AppGraph
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** 从 GitHub Releases 解析出的更新信息。 */
data class UpdateRelease(
    val tagName: String,
    val version: String,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val apkUrl: String?,
    val apkName: String?,
    val apkSize: Long,
)

/** 一次检查的结果，供自动检查静默处理、手动检查给出提示。 */
sealed interface UpdateCheckOutcome {
    data class Available(val release: UpdateRelease) : UpdateCheckOutcome
    data object UpToDate : UpdateCheckOutcome
    data object Failed : UpdateCheckOutcome
    data object Skipped : UpdateCheckOutcome
}

/**
 * 新版本检查。参考 md3Music / PiliPlus 的做法：
 * - 启动后延迟检查一次；
 * - 12 小时内不重复查询；
 * - 仅在远端版本比当前版本新时弹窗；
 * - 用户选择「不再提醒」后永久关闭自动检查。
 */
object UpdateChecker {
    private const val OWNER = "frestoy5"
    private const val REPO = "NekoCloudMusic"
    private const val CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L
    private const val API_URL = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    /**
     * 检查最新版本。
     * @param manual 手动检查时忽略「12 小时」与「新版本提醒开关」限制，并返回可提示的结果；
     *               自动检查失败/无更新时静默，由调用方决定不弹窗。
     */
    suspend fun check(manual: Boolean = false): UpdateCheckOutcome = withContext(Dispatchers.IO) {
        val store = AppGraph.store
        val now = System.currentTimeMillis()
        if (!manual) {
            if (!store.updateReminderEnabled) return@withContext UpdateCheckOutcome.Skipped
            if (now - store.updateLastCheckMs < CHECK_INTERVAL_MS) return@withContext UpdateCheckOutcome.Skipped
        }

        val release = runCatching { fetchLatest() }.getOrNull()
        store.updateLastCheckMs = now
        if (release == null) return@withContext UpdateCheckOutcome.Failed
        if (isNewer(release.version, BuildConfig.VERSION_NAME)) {
            UpdateCheckOutcome.Available(release)
        } else {
            UpdateCheckOutcome.UpToDate
        }
    }

    private fun fetchLatest(): UpdateRelease? {
        val request = Request.Builder()
            .url(API_URL)
            .header("User-Agent", "NekoCloudMusic/${BuildConfig.VERSION_NAME}")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val raw = response.body?.string().orEmpty()
            if (raw.isBlank()) return null
            val json = JSONObject(raw)
            val tagName = json.optString("tag_name").trim()
            if (tagName.isEmpty()) return null
            val version = tagName.removePrefix("v").removePrefix("V")
            val assets = json.optJSONArray("assets")
            var apk: JSONObject? = null
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val item = assets.optJSONObject(i) ?: continue
                    val name = item.optString("name")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apk = item
                        break
                    }
                }
            }
            return UpdateRelease(
                tagName = tagName,
                version = version,
                name = json.optString("name").ifBlank { tagName },
                body = json.optString("body"),
                htmlUrl = json.optString("html_url"),
                apkUrl = apk?.optString("browser_download_url")?.takeIf { it.startsWith("http") },
                apkName = apk?.optString("name")?.takeIf { it.isNotBlank() },
                apkSize = apk?.optLong("size") ?: 0L,
            )
        }
    }

    /** 解析版本号并比较，忽略 -beta 之类的后缀。 */
    fun isNewer(remote: String, local: String): Boolean {
        val a = parseVersion(remote) ?: return false
        val b = parseVersion(local) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val left = a.getOrNull(i) ?: 0
            val right = b.getOrNull(i) ?: 0
            if (left != right) return left > right
        }
        return false
    }

    private fun parseVersion(text: String): List<Int>? {
        val cleaned = text.trim().removePrefix("v").removePrefix("V")
        val head = cleaned.substringBefore('-').substringBefore('+')
        val parts = head.split('.').mapNotNull { it.toIntOrNull() }
        return parts.takeIf { it.isNotEmpty() }
    }

    /** 下载 APK 到应用私有目录，返回文件。 */
    suspend fun downloadApk(
        context: Context,
        release: UpdateRelease,
        onProgress: (Float) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val url = release.apkUrl ?: throw IOException("release has no apk asset")
        val safeName = (release.apkName ?: "CloudMusic-${release.version}.apk")
            .substringAfterLast('/')
            .ifBlank { "CloudMusic-${release.version}.apk" }
        val dir = File(context.filesDir, "updates").apply { mkdirs() }
        val file = File(dir, safeName)
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "NekoCloudMusic/${BuildConfig.VERSION_NAME}")
            .header("Accept", "application/octet-stream")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("empty response")
            val total = body.contentLength().takeIf { it > 0 } ?: release.apkSize
            var done = 0L
            var lastReported = -1
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) {
                            val progress = (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            val percent = (progress * 100f).toInt()
                            if (percent != lastReported) {
                                lastReported = percent
                                withContext(Dispatchers.Main) { onProgress(progress) }
                            }
                        }
                    }
                }
            }
        }
        file
    }

    /**
     * 拉起系统安装器。Android 8+ 需要「安装未知应用」权限；没有权限时跳到授权页并返回 false。
     */
    fun installApk(context: Context, file: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
            return false
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }
}
