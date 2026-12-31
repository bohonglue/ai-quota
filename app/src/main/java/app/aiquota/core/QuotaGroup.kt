package app.aiquota.core

import kotlin.math.floor

/** 一組共用同一份額度的模型現在還能不能用 */
enum class QuotaStatus {
    OK, LOW, OUT,

    /** 數字太舊，不能保證還能用 */
    STALE,
}

/** 超過這個時間沒更新的數字就算太舊 */
const val STALE_MS = 10 * 60_000L

fun QuotaSnapshot.isStale(now: Long = System.currentTimeMillis()): Boolean =
    updatedAt > 0 && now - updatedAt >= STALE_MS

/** 這組模型現在的狀態。額度只會越用越少，所以「用完」在重設前都算數，其他的太舊就不敢保證 */
fun QuotaSnapshot.statusOf(group: QuotaGroup, now: Long = System.currentTimeMillis()): QuotaStatus {
    val status = group.status(now)
    return if (status != QuotaStatus.OUT && isStale(now)) QuotaStatus.STALE else status
}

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

    /**
     * 拿來判斷能不能用的額度：重設時間已過的數字是舊的，不算；
     * 只限單一模型的（例如「每週 · Opus」）用完時其他模型還能用，也不算。
     */
    private fun active(now: Long) =
        windows.filter { (it.resetsAt == null || it.resetsAt > now) && !it.isSingleModel }

    companion object {
        const val LOW_PERCENT = 10
    }
}

/** 剩餘百分比，無條件捨去（和 Antigravity 電腦版一致） */
val QuotaWindow.remainingPercent: Int
    get() = floor(100.0 - usedPercent + 1e-6).toInt().coerceIn(0, 100)

val QuotaWindow.isUsedUp: Boolean get() = remainingPercent <= 0

/** 「每週 · Opus」→「Opus」；整組共用的額度是 null */
private val QuotaWindow.singleModel: String?
    get() = label.substringAfter(" · ", "").takeIf { it.isNotEmpty() && it != "所有模型" }

private val QuotaWindow.isSingleModel: Boolean get() = singleModel != null

/** 白話的額度名稱：「這 5 小時」「這週」「這週的 Opus」 */
val QuotaWindow.plainLabel: String
    get() {
        val period = when {
            "5 小時" in label || label.startsWith("目前用量") -> "這 5 小時"
            label.startsWith("每週") -> "這週"
            else -> return label
        }
        return singleModel?.let { "${period}的 $it" } ?: period
    }

/** 依分組整理，順序和服務回傳的一樣 */
fun List<QuotaWindow>.grouped(): List<QuotaGroup> =
    groupBy { it.group }.map { (name, ws) -> QuotaGroup(name, ws.firstNotNullOfOrNull { it.models }, ws) }
