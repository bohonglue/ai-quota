package app.aiquota

import app.aiquota.core.QuotaWindow
import app.aiquota.core.TimeFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.TimeZone

class ResetDateTest {
    private val saved = TimeZone.getDefault()
    private val now = at("2026-12-31T18:39:00")

    @Before fun taipei() = TimeZone.setDefault(TimeZone.getTimeZone("Asia/Taipei"))
    @After fun restore() = TimeZone.setDefault(saved)

    private fun at(taipei: String) = Instant.parse("$taipei+08:00").toEpochMilli()
    private fun w(resetsAt: Long?, used: Double = 24.0) = QuotaWindow("每週上限", used, resetsAt)

    @Test
    fun `每個重設時間都有日期`() {
        val tonight = w(at("2026-12-31T23:10:00"))
        assertEquals("12月31日 下午11:10 重設", TimeFormat.reset(tonight, now))
        assertEquals("12/31 下午11:10 重設", TimeFormat.resetShort(tonight, now))
        assertEquals("12/31 23:10", TimeFormat.resetCompact(tonight, now))

        val nextYear = w(at("2027-01-05T21:00:00"))
        assertEquals("1月5日 週二 下午9:00 重設", TimeFormat.reset(nextYear, now))
        assertEquals("1/5 週二 下午9:00 重設", TimeFormat.resetShort(nextYear, now))
        assertEquals("1/5 21:00", TimeFormat.resetCompact(nextYear, now))
        assertEquals("1月7日 週四 上午4:01 重設", TimeFormat.reset(w(at("2027-01-07T04:01:00")), now))
    }

    @Test
    fun `沒有重設時間就直說`() {
        assertEquals("還沒起算", TimeFormat.reset(w(null, used = 0.0), now))
        assertEquals("時間不明", TimeFormat.reset(w(null), now))
        assertEquals("已重設", TimeFormat.reset(w(now - 1), now))
    }
}
