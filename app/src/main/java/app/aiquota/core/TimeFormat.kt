package app.aiquota.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 重設時間的顯示：24 小時內「下午8:50」，再久一點「週二 下午9:00」，超過一週「12月1日 上午9:18」 */
object TimeFormat {
    private val locale = Locale.TRADITIONAL_CHINESE
    private val time = DateTimeFormatter.ofPattern("ah:mm", locale)
    private val weekdayTime = DateTimeFormatter.ofPattern("EEE ah:mm", locale)
    private val dateTime = DateTimeFormatter.ofPattern("M月d日 ah:mm", locale)
    private val clock = DateTimeFormatter.ofPattern("HH:mm", locale)

    fun reset(epochMs: Long?, now: Long = System.currentTimeMillis()): String = when {
        epochMs == null -> ""
        epochMs <= now -> "已重設"
        else -> "${moment(epochMs, now)} 重設"
    }

    /** 未來的時間點：「下午8:50」「週二 下午9:00」 */
    fun moment(epochMs: Long, now: Long = System.currentTimeMillis()): String {
        val t = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        val diff = epochMs - now
        return when {
            diff < 20 * HOUR -> time.format(t)
            diff < 6 * DAY -> weekdayTime.format(t)
            else -> dateTime.format(t)
        }
    }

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

    /** 短版，給通知收合時用：「2小時後」「週二」 */
    fun resetShort(epochMs: Long?, now: Long = System.currentTimeMillis()): String {
        if (epochMs == null) return ""
        val diff = epochMs - now
        if (diff <= 0) return ""
        val t = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        return when {
            diff < HOUR -> "${diff / 60_000 + 1}分後"
            diff < 20 * HOUR -> time.format(t)
            else -> DateTimeFormatter.ofPattern("EEE", locale).format(t)
        }
    }

    /** 最短版，給通知展開的一行用：「20:50」「週六 21:00」或「12/8 21:00」 */
    fun resetCompact(epochMs: Long?, now: Long = System.currentTimeMillis()): String {
        if (epochMs == null || epochMs <= now) return ""
        val t = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        val diff = epochMs - now
        return when {
            diff < 20 * HOUR -> clock.format(t)
            diff < 6 * DAY -> DateTimeFormatter.ofPattern("EEE HH:mm", locale).format(t)
            else -> DateTimeFormatter.ofPattern("M/d HH:mm", locale).format(t)
        }
    }

    fun clock(epochMs: Long): String =
        clock.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

    fun percent(p: Double): String = "${Math.round(p.coerceIn(0.0, 100.0))}%"

    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
}
