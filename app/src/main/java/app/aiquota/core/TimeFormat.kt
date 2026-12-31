package app.aiquota.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 重設時間的顯示：一律寫出日期，超過 20 小時的再加上星期幾 */
object TimeFormat {
    private val locale = Locale.TRADITIONAL_CHINESE
    private val dateTime = DateTimeFormatter.ofPattern("M月d日 ah:mm", locale)
    private val dateWeekdayTime = DateTimeFormatter.ofPattern("M月d日 EEE ah:mm", locale)
    private val shortDateTime = DateTimeFormatter.ofPattern("M/d ah:mm", locale)
    private val shortDateWeekdayTime = DateTimeFormatter.ofPattern("M/d EEE ah:mm", locale)
    private val compact = DateTimeFormatter.ofPattern("M/d HH:mm", locale)
    private val clock = DateTimeFormatter.ofPattern("HH:mm", locale)

    /** App 用：「1月5日 週二 下午9:00 重設」 */
    fun reset(w: QuotaWindow, now: Long = System.currentTimeMillis()): String =
        resetText(w, now) { "${moment(it, now)} 重設" }

    /** 桌面小工具用：「1/5 週二 下午9:00 重設」 */
    fun resetShort(w: QuotaWindow, now: Long = System.currentTimeMillis()): String =
        resetText(w, now) { "${momentShort(it, now)} 重設" }

    /** 通知展開的一行用，最短：「1/5 21:00」 */
    fun resetCompact(w: QuotaWindow, now: Long = System.currentTimeMillis()): String =
        resetText(w, now) { compact.format(local(it)) }

    /** 服務沒給重設時間時直說，不自己猜一個；完全沒用過的額度，要開始用才會起算 */
    private fun resetText(w: QuotaWindow, now: Long, format: (Long) -> String): String = when {
        w.resetsAt == null -> if (w.usedPercent <= 0.0) "還沒起算" else "時間不明"
        w.resetsAt <= now -> "已重設"
        else -> format(w.resetsAt)
    }

    /** 未來的時間點：「12月31日 下午8:50」「1月5日 週二 下午9:00」 */
    fun moment(epochMs: Long, now: Long = System.currentTimeMillis()): String =
        (if (epochMs - now < 20 * HOUR) dateTime else dateWeekdayTime).format(local(epochMs))

    /** 同上，短版：「12/31 下午8:50」「1/5 週二 下午9:00」 */
    fun momentShort(epochMs: Long, now: Long = System.currentTimeMillis()): String =
        (if (epochMs - now < 20 * HOUR) shortDateTime else shortDateWeekdayTime).format(local(epochMs))

    private fun local(epochMs: Long) = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())

    /** 還要多久：「約 35 分鐘後」「約 22 小時後」「約 5 天後」 */
    fun until(epochMs: Long, now: Long = System.currentTimeMillis()): String {
        val diff = (epochMs - now).coerceAtLeast(0)
        return when {
            diff < HOUR -> "約 ${diff / 60_000 + 1} 分鐘後"
            diff < 2 * DAY -> "約 ${Math.round(diff / HOUR.toDouble())} 小時後"
            else -> "約 ${Math.round(diff / DAY.toDouble())} 天後"
        }
    }

    /** 過了多久：「剛剛」「12 分鐘前」「3 小時前」 */
    fun ago(epochMs: Long, now: Long = System.currentTimeMillis()): String {
        val diff = now - epochMs
        return when {
            diff < 60_000 -> "剛剛"
            diff < HOUR -> "${diff / 60_000} 分鐘前"
            diff < 2 * DAY -> "${diff / HOUR} 小時前"
            else -> "${diff / DAY} 天前"
        }
    }

    fun clock(epochMs: Long): String =
        clock.format(local(epochMs))

    fun percent(p: Double): String = "${Math.round(p.coerceIn(0.0, 100.0))}%"

    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
}
