package app.aiquota

import app.aiquota.core.QuotaSnapshot
import app.aiquota.core.QuotaStatus
import app.aiquota.core.QuotaWindow
import app.aiquota.core.STALE_MS
import app.aiquota.core.TimeFormat
import app.aiquota.core.grouped
import app.aiquota.core.statusOf
import app.aiquota.refresh.RefreshPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoRefreshTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    private fun status(used: Double, ageMs: Long, resetsAt: Long = now + 60 * minute): QuotaStatus {
        val s = QuotaSnapshot("x", windows = listOf(QuotaWindow("5 小時限制", used, resetsAt)), updatedAt = now - ageMs)
        return s.statusOf(s.windows.grouped().single(), now)
    }

    @Test
    fun `太舊的數字不再說可以用`() {
        assertEquals(QuotaStatus.OK, status(54.0, STALE_MS - 1))
        assertEquals(QuotaStatus.STALE, status(54.0, STALE_MS))
        assertEquals(QuotaStatus.STALE, status(95.0, STALE_MS))
    }

    @Test
    fun `用完的在重設前都算用完，重設後才算太舊`() {
        assertEquals(QuotaStatus.OUT, status(100.0, 60 * minute))
        assertEquals(QuotaStatus.STALE, status(100.0, 60 * minute, resetsAt = now - 1))
    }

    @Test
    fun `夠舊才更新，失敗後先等一下`() {
        assertFalse(RefreshPolicy.isDue(now, now - minute, 2 * minute, 0))
        assertTrue(RefreshPolicy.isDue(now, now - 2 * minute, 2 * minute, 0))
        assertTrue(RefreshPolicy.isDue(now, 0, 2 * minute, 0))
        assertFalse(RefreshPolicy.isDue(now, 0, 2 * minute, now + 1))
        assertTrue("手機時間被往回調", RefreshPolicy.isDue(now, now + 60 * minute, 2 * minute, 0))
    }

    @Test
    fun `查太頻繁或要重新登入時等比較久`() {
        val ok = QuotaSnapshot("x", updatedAt = now)
        val failed = ok.copy(error = "網路連線失敗")
        assertEquals(0L, RefreshPolicy.notBefore(now, ok, false))
        assertEquals(now + 2 * minute, RefreshPolicy.notBefore(now, failed, false))
        assertEquals(now + 15 * minute, RefreshPolicy.notBefore(now, failed, true))
        assertEquals(now + 15 * minute, RefreshPolicy.notBefore(now, failed.copy(needsLogin = true), false))
    }

    @Test
    fun `過了多久`() {
        assertEquals("剛剛", TimeFormat.ago(now - 59_000, now))
        assertEquals("29 分鐘前", TimeFormat.ago(now - 29 * minute, now))
        assertEquals("3 小時前", TimeFormat.ago(now - 200 * minute, now))
    }
}
