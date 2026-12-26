package top.aryun.cloudmusic.util

import android.content.Context
import android.content.ClipData
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import top.aryun.cloudmusic.BuildConfig
import top.aryun.cloudmusic.R
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 轻量日志封装（接口与移植的 NeriPlayer 代码保持一致：tag + message + 可选 Throwable）。
 *
 * 除 logcat 外，初始化后还会追加到 `filesDir/logs/app.log`，供「设置 → 存储与缓存」
 * 导出 ZIP 分享。未捕获异常单独写入 `crash.log`，方便定位闪退。
 */
object NPLogger {

    private const val PREFIX = "YZ-"
    private const val MAX_LOG_BYTES = 2L * 1024L * 1024L
    private const val MAX_MESSAGE_CHARS = 4_000
    private val lock = Any()
    private var logDir: File? = null
    private var logFile: File? = null

    /** Application 启动时调用一次；未初始化时日志只进 logcat。 */
    fun init(context: Context) {
        synchronized(lock) {
            if (logDir != null) return
            val dir = File(context.applicationContext.filesDir, "logs").apply { mkdirs() }
            logDir = dir
            logFile = File(dir, "app.log")
        }
    }

    fun d(tag: String, message: String) {
        Log.d(PREFIX + tag, message)
        append("D", tag, message, null)
    }

    fun i(tag: String, message: String) {
        Log.i(PREFIX + tag, message)
        append("I", tag, message, null)
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        if (throwable != null) Log.w(PREFIX + tag, message, throwable) else Log.w(PREFIX + tag, message)
        append("W", tag, message, throwable)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        if (throwable != null) Log.e(PREFIX + tag, message, throwable) else Log.e(PREFIX + tag, message)
        append("E", tag, message, throwable)
    }

    fun crash(thread: Thread, throwable: Throwable) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        append(
            level = "F",
            tag = "Crash",
            message = "Uncaught in thread ${thread.name}",
            throwable = throwable,
            stamp = stamp,
            crashing = true,
        )
    }

    private fun append(
        level: String,
        tag: String,
        message: String,
        throwable: Throwable?,
        stamp: String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date()),
        crashing: Boolean = false,
    ) {
        val file = synchronized(lock) {
            val f = if (crashing) logDir?.let { File(it, "crash.log") } else logFile
            if (f == null) return
            rotateIfNeeded(f, if (crashing) 1024L * 1024L else MAX_LOG_BYTES)
            f
        }
        val safeMessage = message.take(MAX_MESSAGE_CHARS)
        val line = buildString {
            append(stamp).append(' ').append(level).append('/').append(tag).append(": ").append(safeMessage)
            if (throwable != null) {
                appendLine()
                append(throwable.stackTraceToString().take(MAX_MESSAGE_CHARS * 2))
            }
            appendLine()
        }
        runCatching {
            synchronized(lock) { file.appendText(line, Charsets.UTF_8) }
        }
    }

    private fun rotateIfNeeded(file: File, limit: Long) {
        if (!file.exists() || file.length() < limit) return
        val backup = File(file.parentFile, file.name + ".1")
        runCatching {
            if (backup.exists()) backup.delete()
            file.renameTo(backup)
        }
    }

    /** 打包全部日志 + 设备信息到 cache/exports，返回生成的 zip。 */
    fun exportLogsZip(context: Context): File {
        val dir = logDir
        val app = context.applicationContext
        val exportDir = File(app.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val zipFile = File(exportDir, "cloudmusic-logs-$stamp.zip")
        ZipOutputStream(FileOutputStream(zipFile).buffered()).use { zip ->
            dir?.listFiles()
                ?.filter { it.isFile }
                ?.sortedBy { it.name }
                ?.forEach { source ->
                    zip.putNextEntry(ZipEntry(source.name))
                    FileInputStream(source).use { input -> input.copyTo(zip) }
                    zip.closeEntry()
                }
            val info = buildString {
                appendLine("app=${BuildConfig.APPLICATION_ID}")
                appendLine("version=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT}")
                appendLine("device=${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("exported=${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            }
            zip.putNextEntry(ZipEntry("device-info.txt"))
            zip.write(info.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return zipFile
    }

    /** 生成日志 ZIP 并通过系统分享面板发送（可分享到 QQ / 微信）。 */
    fun shareLogs(context: Context) {
        val zip = exportLogsZip(context)
        val uri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            zip,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, "cloudmusic-logs", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, context.getString(R.string.log_share_title))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }
}
