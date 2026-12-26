package top.aryun.cloudmusic.core.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import top.aryun.cloudmusic.R
import top.aryun.cloudmusic.core.AppGraph
import top.aryun.cloudmusic.core.model.Source
import top.aryun.cloudmusic.util.AppLocale
import top.aryun.cloudmusic.util.NPLogger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 单次领取结果。 */
data class KugouVipClaimResult(
    val success: Boolean,
    val message: String,
)

/**
 * 酷狗概念版每日会员领取任务。
 *
 * 流程与 E-cells-Music 的 `VipBackgroundTask` 一致：
 * 查本月领取记录 → 今天没领就领取 → 等 1 秒尝试升级成概念版 VIP。
 * 自动领取按「账号 + 日期」去重，失败不记去重键，当天还能再试。
 */
object KugouVipManager {

    private const val TAG = "KugouVipManager"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    /** 后台静默触发（应用启动 / 回到前台 / 开始播放时调用）。 */
    fun scheduleAutoClaim() {
        scope.launch {
            runCatching { autoClaimIfNeeded() }
                .onFailure { NPLogger.w(TAG, "自动领取失败：${it.message}", it) }
        }
    }

    /** 自动领取；未登录、关闭自动领取或今天已执行过时直接跳过。 */
    suspend fun autoClaimIfNeeded(): KugouVipClaimResult? {
        val store = AppGraph.store
        if (!store.kugouAutoClaimVip || !KugouApi.isLoggedIn) return null
        val runKey = runKey() ?: return null
        if (store.kugouVipLastRunKey == runKey) return null
        return mutex.withLock {
            // 可能在等锁期间被另一个入口领完
            if (!store.kugouAutoClaimVip || store.kugouVipLastRunKey == runKey) return@withLock null
            performClaim(runKey)
        }
    }

    /** 手动领取：跳过今天已领取的去重。 */
    suspend fun claimNow(): KugouVipClaimResult = mutex.withLock {
        if (!KugouApi.isLoggedIn) {
            return@withLock KugouVipClaimResult(
                success = false,
                message = AppLocale.string(R.string.kugou_vip_need_login),
            )
        }
        performClaim(runKey(), recordRunKey = true)
    }

    private suspend fun performClaim(runKey: String?, recordRunKey: Boolean = true): KugouVipClaimResult {
        val store = AppGraph.store
        val result = runCatching {
            val history = KugouApi.vipReceiveHistory()
            val today = todayDate()
            val records = history.optJSONArray("list")
                ?: history.optJSONArray("records")
                ?: history.optJSONArray("data")
            var todayRecord: JSONObject? = null
            if (records != null) {
                for (i in 0 until records.length()) {
                    val item = records.optJSONObject(i) ?: continue
                    if (item.optString("day") == today) {
                        todayRecord = item
                        break
                    }
                }
            }
            when {
                todayRecord == null -> {
                    if (!KugouApi.claimDailyVip()) {
                        KugouVipClaimResult(false, AppLocale.string(R.string.kugou_vip_claim_failed))
                    } else {
                        delay(1_000)
                        val upgraded = runCatching { KugouApi.upgradeVipReward() }.getOrDefault(false)
                        KugouVipClaimResult(
                            success = true,
                            message = AppLocale.string(
                                if (upgraded) R.string.kugou_vip_claim_upgraded
                                else R.string.kugou_vip_claim_no_upgrade,
                            ),
                        )
                    }
                }

                todayRecord.optString("vip_type") == "tvip" -> {
                    val upgraded = runCatching { KugouApi.upgradeVipReward() }.getOrDefault(false)
                    KugouVipClaimResult(
                        success = true,
                        message = AppLocale.string(
                            if (upgraded) R.string.kugou_vip_upgrade_done
                            else R.string.kugou_vip_already_tvip,
                        ),
                    )
                }

                else -> KugouVipClaimResult(true, AppLocale.string(R.string.kugou_vip_already_claimed))
            }
        }.getOrElse {
            NPLogger.w(TAG, "领取过程异常：${it.message}", it)
            KugouVipClaimResult(false, AppLocale.string(R.string.kugou_vip_claim_error, it.message.orEmpty()))
        }

        store.kugouVipLastStatus = if (result.success) "success" else "failed"
        store.kugouVipLastMessage = result.message
        store.kugouVipLastTime = System.currentTimeMillis()
        if (recordRunKey && result.success && runKey != null) {
            store.kugouVipLastRunKey = runKey
        }
        runCatching { KugouApi.refreshVipInfo() }
        return result
    }

    fun statusText(): String {
        val store = AppGraph.store
        val message = store.kugouVipLastMessage
        return when (store.kugouVipLastStatus) {
            "success" -> AppLocale.string(
                R.string.kugou_vip_last_success,
                formatTime(store.kugouVipLastTime),
            )
            "failed" -> AppLocale.string(
                R.string.kugou_vip_last_failed,
                message.ifBlank { AppLocale.string(R.string.kugou_vip_retry_later) },
            )
            else -> if (KugouApi.isLoggedIn) {
                AppLocale.string(R.string.kugou_vip_idle_logged_in)
            } else {
                AppLocale.string(R.string.kugou_vip_need_login)
            }
        }
    }

    private fun runKey(): String? {
        val userid = AppGraph.store.cookieMap(Source.KUGOU)["userid"].orEmpty()
        return userid.takeIf { it.isNotBlank() }?.let { "$it@${todayDate()}" }
    }

    private fun todayDate(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun formatTime(timeMs: Long): String {
        if (timeMs <= 0L) return ""
        return SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(timeMs))
    }
}
