package app.aiquota.refresh

import app.aiquota.core.QuotaSnapshot

/** 自動更新的節奏：什麼時候該再查一次、查詢失敗後要等多久 */
object RefreshPolicy {
    /** 多久檢查一次有沒有該更新的 */
    const val TICK_MS = 60_000L

    /** 剛打開 App 時，超過這個時間的數字就重新查 */
    const val ON_OPEN_MS = 60_000L

    private const val RETRY_MS = 2 * 60_000L
    private const val BACKOFF_MS = 15 * 60_000L

    /** 數字比 [maxAge] 舊，而且不在失敗後的等待時間內，就該更新 */
    fun isDue(now: Long, updatedAt: Long, maxAge: Long, notBefore: Long): Boolean =
        now >= notBefore && (now - updatedAt >= maxAge || updatedAt > now)

    /** 這次查詢之後，最早什麼時候可以再自動查。伺服器說太頻繁、或要重新登入時，等久一點 */
    fun notBefore(now: Long, result: QuotaSnapshot, rateLimited: Boolean): Long = when {
        rateLimited || result.needsLogin -> now + BACKOFF_MS
        result.error != null -> now + RETRY_MS
        else -> 0L
    }
}
