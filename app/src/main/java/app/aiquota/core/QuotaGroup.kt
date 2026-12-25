package app.aiquota.core

import kotlin.math.floor

/** 一組共用同一份額度的模型現在還能不能用 */
enum class QuotaStatus { OK, LOW, OUT }

/**
 * 共用同一份額度的一組模型，例如 Antigravity 的「Gemini 模型」。
 * 組內任何一條額度用完，整組就不能用，要等那條重設。
 */
data class QuotaGroup(
    /** null 代表這家 AI 沒有分組 */
    val name: String?,
    val models: String?,
    val windows: List<QuotaWindow>,
) {
    /** 目前最卡的一條：已用完的裡面最晚重設的；都沒用完就是用最多的 */
    fun tightest(now: Long = System.currentTimeMillis()): QuotaWindow? {
        val active = active(now)
        return active.filter { it.isUsedUp }.maxByOrNull { it.resetsAt ?: Long.MAX_VALUE }
            ?: active.maxByOrNull { it.usedPercent }
    }

    fun remainingPercent(now: Long = System.currentTimeMillis()): Int =
        tightest(now)?.remainingPercent ?: 100

    fun status(now: Long = System.currentTimeMillis()): QuotaStatus {
        val left = remainingPercent(now)
        return when {
            left <= 0 -> QuotaStatus.OUT
            left <= LOW_PERCENT -> QuotaStatus.LOW
            else -> QuotaStatus.OK
        }
    }

    /** 重設時間已過的額度，畫面上的數字是舊的，不拿來判斷能不能用 */
    private fun active(now: Long) = windows.filter { it.resetsAt == null || it.resetsAt > now }

    companion object {
        const val LOW_PERCENT = 10
    }
}

/** 剩餘百分比，無條件捨去（和 Antigravity 電腦版一致） */
val QuotaWindow.remainingPercent: Int
    get() = floor(100.0 - usedPercent + 1e-6).toInt().coerceIn(0, 100)

val QuotaWindow.isUsedUp: Boolean get() = remainingPercent <= 0

/** 依分組整理，順序和服務回傳的一樣 */
fun List<QuotaWindow>.grouped(): List<QuotaGroup> =
    groupBy { it.group }.map { (name, ws) -> QuotaGroup(name, ws.firstNotNullOfOrNull { it.models }, ws) }
