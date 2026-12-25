package app.aiquota

import app.aiquota.core.QuotaStatus
import app.aiquota.core.QuotaWindow
import app.aiquota.core.grouped
import app.aiquota.core.plainLabel
import app.aiquota.core.remainingPercent
import app.aiquota.provider.GoogleProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class AntigravityQuotaTest {
    private val now = Instant.parse("2026-12-25T14:33:00Z").toEpochMilli()

    private val summary = JSONObject(
        """
        {"groups":[
          {"displayName":"Gemini Models","description":"Models within this group: Gemini Flash, Gemini Pro","buckets":[
            {"bucketId":"gemini-weekly","window":"weekly","remainingFraction":0.29,"resetTime":"2026-12-30T19:33:00Z"},
            {"bucketId":"gemini-5h","window":"5h","remainingFraction":0.016,"resetTime":"2026-12-25T15:07:00Z"}]},
          {"displayName":"Claude and GPT models","description":"Models within this group: Claude Opus, Claude Sonnet, GPT-OSS","buckets":[
            {"bucketId":"3p-weekly","window":"weekly","remainingFraction":0,"resetTime":"2026-12-26T13:29:00Z"},
            {"bucketId":"3p-5h","window":"5h","remainingFraction":1}]}
        ]}
        """,
    )

    @Test
    fun `每組模型各自保留自己的額度`() {
        val groups = GoogleProvider.parseSummary(summary).grouped()
        assertEquals(listOf("Gemini 模型", "Claude / GPT 模型"), groups.map { it.name })
        assertEquals("Gemini Flash、Gemini Pro", groups[0].models)
        assertEquals(listOf(1, 29), groups[0].windows.map { it.remainingPercent })
        assertEquals(listOf(100, 0), groups[1].windows.map { it.remainingPercent })
        assertEquals(QuotaStatus.LOW, groups[0].status(now))
        assertEquals(QuotaStatus.OUT, groups[1].status(now))
        assertEquals("每週上限", groups[1].tightest(now)?.label)
    }

    @Test
    fun `兩條都用完時以最晚重設的為準`() {
        val g = listOf(
            QuotaWindow("每週上限", 100.0, now + 2000),
            QuotaWindow("5 小時限制", 100.0, now + 1000),
        ).grouped().single()
        assertEquals("每週上限", g.tightest(now)?.label)
    }

    @Test
    fun `Antigravity 回傳的每份額度都保留`() {
        val windows = GoogleProvider.parseSummary(
            JSONObject(
                """
                {"groups":[
                  {"displayName":"Gemini Models","buckets":[
                    {"bucketId":"gemini-pro-weekly","displayName":"Pro","window":"weekly","remainingFraction":0},
                    {"bucketId":"gemini-weekly","window":"weekly","remainingFraction":0.5},
                    {"bucketId":"gemini-daily","displayName":"Daily Limit","window":"daily","remainingFraction":0.7},
                    {"bucketId":"gemini-5h","window":"5h","remainingFraction":0.9}]},
                  {"displayName":"Gemini 4 Argon","buckets":[
                    {"bucketId":"gemini-argon-wtu-weekly","window":"weekly","remainingFraction":0.95}]}
                ]}
                """,
            ),
        )
        val groups = windows.grouped()
        assertEquals(listOf("Gemini 模型", "Gemini 4 Argon"), groups.map { it.name })
        assertEquals(listOf("這 5 小時", "這週", "這週的 Pro", "Daily Limit"), groups[0].windows.map { it.plainLabel })
        assertEquals(listOf(90, 50, 0, 70), groups[0].windows.map { it.remainingPercent })
        assertEquals(QuotaStatus.OK, groups[0].status(now))
        assertEquals(95, groups[1].remainingPercent(now))
    }

    @Test
    fun `單一模型用完不影響整體`() {
        val g = listOf(
            QuotaWindow("5 小時限制", 20.0, now + 1000),
            QuotaWindow("每週 · Opus", 100.0, now + 2000),
        ).grouped().single()
        assertEquals(QuotaStatus.OK, g.status(now))
        assertEquals(listOf("這 5 小時", "這週的 Opus"), g.windows.map { it.plainLabel })
    }

    @Test
    fun `重設時間過了就不再算用完`() {
        val groups = GoogleProvider.parseSummary(summary).grouped()
        assertEquals(QuotaStatus.OK, groups[1].status(Instant.parse("2026-12-26T13:30:00Z").toEpochMilli()))
    }

    @Test
    fun `舊版存下的資料沒有分組也能讀`() {
        val w = QuotaWindow.fromJson(JSONObject("""{"label":"每週上限","used":8,"reset":null}"""))
        assertNull(w.group)
        val grouped = GoogleProvider.parseSummary(summary).first()
        assertEquals(grouped, QuotaWindow.fromJson(JSONObject(grouped.toJson().toString())))
    }
}
