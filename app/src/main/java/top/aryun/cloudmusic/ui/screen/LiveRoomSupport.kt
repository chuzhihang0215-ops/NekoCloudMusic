package top.aryun.cloudmusic.ui.screen

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.FileOutputStream
import top.aryun.cloudmusic.R
import top.aryun.cloudmusic.core.net.BiliLiveEmote
import top.aryun.cloudmusic.core.net.BiliLiveMsg
import top.aryun.cloudmusic.core.net.BiliLiveRankType
import top.aryun.cloudmusic.core.net.BiliSuperChat

internal const val LIVE_MAX_DRAFT = 40
internal const val LIVE_MAX_CHAT = 500
internal const val LIVE_MAX_FLOAT = 200
internal const val LIVE_MAX_FLOATING_ON_SCREEN = 48
internal const val LIVE_LANE_COUNT = 5
internal const val LIVE_SCROLL_DURATION_NS = 9_000_000_000L
internal const val LIVE_STATIC_DURATION_NS = 4_500_000_000L
internal const val LIVE_MAX_STATIC_LINES = 3

internal const val LIVE_ASPECT_FIT = 0
internal const val LIVE_ASPECT_ZOOM = 1
internal const val LIVE_ASPECT_FILL = 2

internal enum class LiveMenuAction {
    COPY_LINK,
    SHARE,
    OPEN_BILI,
    OPEN_WEB,
    PLAY_INFO,
    SLEEP_TIMER,
    TOGGLE_BACKGROUND,
    ONLY_AUDIO,
    PIP,
}

internal enum class LiveChatPage { CHAT, SUPER_CHAT }

internal data class LiveDanmakuSettings(
    val enabled: Boolean,
    val opacity: Float,
    val fontScale: Float,
    val showArea: Float,
    val speed: Float,
    val blockColorful: Boolean,
    val blockScroll: Boolean,
    val blockTop: Boolean,
    val blockBottom: Boolean,
)

internal data class LiveChoiceItem(val key: Int, val label: String, val selected: Boolean)

internal sealed interface LiveReportTarget {
    data class Danmaku(val message: BiliLiveMsg) : LiveReportTarget
    data class SuperChat(val item: BiliSuperChat) : LiveReportTarget
}

internal data class FloatingDanmaku(
    val text: String,
    val color: Color,
    val startNs: Long,
    val lane: Int,
    val mode: Int = 1,
)

internal fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

internal fun copyText(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("cloudmusic-live", text))
    Toast.makeText(context, R.string.bili_copied, Toast.LENGTH_SHORT).show()
}

internal fun shareLive(context: Context, roomId: Long, title: String) {
    val url = "https://live.bilibili.com/$roomId"
    val text = if (title.isBlank()) url else "$title\n$url"
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooser = Intent.createChooser(intent, context.getString(R.string.live_share_room))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(chooser)
}

internal fun parseColor(value: String, fallback: Color): Color {
    if (value.isBlank()) return fallback
    val hex = value.trim().removePrefix("#")
    return runCatching {
        when (hex.length) {
            6 -> Color(0xFF000000L or hex.toLong(16))
            8 -> Color(hex.toLong(16))
            else -> fallback
        }
    }.getOrDefault(fallback)
}

internal fun readableDanmakuColor(argb: Int): Color {
    val color = Color(argb)
    val luminance = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
    return if (luminance < 0.35f) Color.White else color
}

internal fun formatClock(totalSec: Long): String {
    val seconds = totalSec.coerceAtLeast(0L)
    val hours = seconds / 3600L
    val minutes = (seconds % 3600L) / 60L
    val remain = seconds % 60L
    return if (hours > 0L) {
        String.format(java.util.Locale.getDefault(), "%d:%02d:%02d", hours, minutes, remain)
    } else {
        String.format(java.util.Locale.getDefault(), "%02d:%02d", minutes, remain)
    }
}

internal fun protocolLabel(protocolName: String): String = when (protocolName) {
    "http_hls" -> "HLS"
    "http_stream" -> "HTTP-FLV"
    else -> protocolName
}

internal fun secureUrl(url: String): String = when {
    url.startsWith("//") -> "https:$url"
    url.startsWith("http://") -> "https://" + url.removePrefix("http://")
    else -> url
}

internal fun emoteHeightDp(emote: BiliLiveEmote): Dp {
    if (emote.height <= 0) return 28.dp
    return (emote.height / 2f).coerceIn(18f, 52f).dp
}

internal fun emoteWidthDp(emote: BiliLiveEmote, height: Dp): Dp {
    if (emote.width <= 0 || emote.height <= 0) return height
    return (height * (emote.width.toFloat() / emote.height.toFloat())).coerceIn(18.dp, 76.dp)
}

internal fun emotePlaceholder(emote: BiliLiveEmote, density: Density): Pair<TextUnit, TextUnit> {
    val height = emoteHeightDp(emote)
    val width = emoteWidthDp(emote, height)
    return with(density) { width.toSp() to height.toSp() }
}

internal fun messageInfo(message: BiliLiveMsg): String = buildString {
    append("uid=").append(message.uid).append('\n')
    append("name=").append(message.userName).append('\n')
    append("text=").append(message.text).append('\n')
    append("id=").append(message.messageId).append('\n')
    append("color=").append(message.color).append('\n')
    append("mode=").append(message.mode).append('\n')
    append("ts=").append(message.checkTs).append('\n')
    append("ct=").append(message.checkCt)
}

internal fun superChatInfo(item: BiliSuperChat): String = buildString {
    append("id=").append(item.id).append('\n')
    append("uid=").append(item.uid).append('\n')
    append("name=").append(item.userName).append('\n')
    append("price=").append(item.price).append('\n')
    append("message=").append(item.message).append('\n')
    append("start_time=").append(item.startTime).append('\n')
    append("end_time=").append(item.endTime).append('\n')
    append("token=").append(item.token)
}

internal fun rankTitle(context: Context, type: BiliLiveRankType): String = context.getString(
    when (type) {
        BiliLiveRankType.ONLINE -> R.string.live_rank_online
        BiliLiveRankType.DAILY -> R.string.live_rank_daily
        BiliLiveRankType.WEEKLY -> R.string.live_rank_weekly
        BiliLiveRankType.MONTHLY -> R.string.live_rank_monthly
    },
)


/**
 * 把 SuperChat 卡片截图保存到相册。
 *
 * Android 10 起走 MediaStore，直接出现在系统相册；Android 8/9 没有存储写权限时
 * 退到应用专属 Pictures 目录，并通知媒体库扫描。
 */
internal fun saveLiveBitmap(context: Context, bitmap: Bitmap, displayName: String): Boolean {
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/CloudMusic",
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching false
            val stream = resolver.openOutputStream(uri) ?: return@runCatching false
            stream.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
                ?: File(context.filesDir, "pictures")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, displayName)
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            MediaScannerConnection.scanFile(
                context,
                arrayOf(file.absolutePath),
                arrayOf("image/png"),
                null,
            )
            true
        }
    }.getOrDefault(false)
}
