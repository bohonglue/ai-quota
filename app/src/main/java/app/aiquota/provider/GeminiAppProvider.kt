package app.aiquota.provider

import android.net.Uri
import android.webkit.CookieManager
import app.aiquota.AiQuotaApp
import app.aiquota.core.LoginExpiredException
import app.aiquota.core.LoginRequest
import app.aiquota.core.QuotaProvider
import app.aiquota.core.QuotaSnapshot
import app.aiquota.core.QuotaWindow
import app.aiquota.core.WebPageReader
import app.aiquota.core.optStringOrNull
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Gemini App（gemini.google.com）的「設定 → 用量限制」。
 *
 * Google 沒有公開讀取這個用量的 API，所以用 App 內網頁登入 gemini.google.com，
 * 之後在背景打開用量頁、讀出「已使用 N%」與「重設時間」。屬實驗性功能，Google 改網頁時可能要跟著修。
 */
object GeminiAppProvider : QuotaProvider {
    override val id = "gemini_app"
    override val name = "Gemini"
    override val color = 0xFF4C8DF6.toInt()
    override val loginHint = "在 App 內登入 gemini.google.com，讀取「設定 → 用量限制」上的目前用量與每週上限（實驗性）。"

    /** 每次都要在背景打開整個網頁，所以間隔長一點 */
    override val autoRefreshMs = 8 * 60_000L

    override val webPageUrl = "https://gemini.google.com/app?hl=zh-TW"

    /**
     * 找用量頁的腳本：已經在用量頁就回傳文字；否則依序嘗試點「用量限制」→「設定」→「主選單」。
     */
    override val pageScript = """
        (function(){
          var t = document.body ? document.body.innerText : '';
          if (/目前用量|Current usage/i.test(t) && /\d\s*%/.test(t) && /每週上限|Weekly limit/i.test(t)) {
            return JSON.stringify({found:true, url:location.href, text:t.slice(0, 6000)});
          }
          var login = /accounts\.google\.com/.test(location.host) ||
            (!!document.querySelector('a[href*="ServiceLogin"],a[href*="accounts.google.com/signin"]') &&
             !document.querySelector('[aria-label*="Google 帳戶"],[aria-label*="Google Account"]'));
          function visible(e){ var r=e.getBoundingClientRect(); return r.width>0 && r.height>0; }
          function clickText(re){
            var els = document.querySelectorAll('a,button,[role=button],[role=menuitem],[role=tab],[role=link],[aria-label]');
            for (var i=0;i<els.length;i++){
              var e=els[i]; var s=(e.getAttribute('aria-label')||'')+' '+(e.innerText||'');
              if (re.test(s) && visible(e)) { e.click(); return true; }
            }
            return false;
          }
          var step = 'none';
          if (!login) {
            if (clickText(/用量限制|Usage limits/i)) step = 'usage';
            else if (clickText(/設定與說明|^\s*設定\s*$|Settings/i)) step = 'settings';
            else if (clickText(/主選單|展開選單|Main menu|Expand menu/i)) step = 'menu';
          }
          return JSON.stringify({found:false, login:login, step:step, url:location.href});
        })()
    """.trimIndent()

    override fun onSignOut() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }

    override fun newWebLogin(): LoginRequest = throw UnsupportedOperationException()
    override suspend fun finishWebLogin(callback: Uri, request: LoginRequest): JSONObject =
        throw UnsupportedOperationException()

    override suspend fun fetch(credentials: JSONObject, save: (JSONObject) -> Unit): QuotaSnapshot {
        val url = credentials.optStringOrNull("usage_url") ?: webPageUrl
        val r = WebPageReader.read(AiQuotaApp.instance, url, pageScript)
            ?: error("Gemini 網頁沒有回應")
        if (r.optBoolean("login")) throw LoginExpiredException("Gemini 登入已過期，請重新登入")
        val windows = if (r.optBoolean("found")) parsePage(r.optString("text")) else emptyList()
        if (windows.isEmpty()) error("找不到用量頁，請在 App 重新登入 Gemini 一次")
        return QuotaSnapshot(
            providerId = id,
            plan = credentials.optStringOrNull("plan"),
            windows = windows,
            updatedAt = System.currentTimeMillis(),
        )
    }

    /** 從「用量限制」頁的文字找出目前用量與每週上限 */
    override fun parsePage(text: String): List<QuotaWindow> {
        val labels = listOf(
            "目前用量" to Regex("目前用量|Current usage", RegexOption.IGNORE_CASE),
            "每週上限" to Regex("每週上限|Weekly limit", RegexOption.IGNORE_CASE),
        )
        val found = labels.mapNotNull { (label, re) -> re.find(text)?.let { Triple(label, it.range.first, it) } }
            .sortedBy { it.second }
        return found.mapIndexedNotNull { i, (label, start, _) ->
            val end = found.getOrNull(i + 1)?.second ?: minOf(text.length, start + 400)
            val seg = text.substring(start, end)
            val pct = Regex("(\\d{1,3}(?:\\.\\d+)?)\\s*%").find(seg)?.groupValues?.get(1)?.toDoubleOrNull()
                ?: return@mapIndexedNotNull null
            val resetText = Regex("(?:重設時間|Resets?(?: at| on)?)\\s*[：:]?\\s*([^\\n]+)", RegexOption.IGNORE_CASE)
                .find(seg)?.groupValues?.get(1)
            QuotaWindow(label, pct, resetText?.let { parseReset(it) })
        }
    }

    /** 「下午9:18」「12月8日上午9:18」「9:18 PM」→ epoch 毫秒 */
    fun parseReset(s: String, now: LocalDateTime = LocalDateTime.now()): Long? {
        val tm = Regex("(上午|下午|凌晨|中午|晚上)?\\s*(\\d{1,2}):(\\d{2})\\s*(AM|PM|am|pm)?").find(s) ?: return null
        var h = tm.groupValues[2].toInt()
        val min = tm.groupValues[3].toInt()
        val zh = tm.groupValues[1]
        val en = tm.groupValues[4].uppercase()
        if ((zh == "下午" || zh == "晚上" || en == "PM") && h < 12) h += 12
        if ((zh == "上午" || zh == "凌晨" || en == "AM") && h == 12) h = 0
        if (h > 23 || min > 59) return null
        val time = LocalTime.of(h, min)
        val md = Regex("(\\d{1,2})月(\\d{1,2})日").find(s)
        val dt = if (md != null) {
            var d = LocalDate.of(now.year, md.groupValues[1].toInt(), md.groupValues[2].toInt())
            if (d.isBefore(now.toLocalDate().minusDays(1))) d = d.plusYears(1)
            d.atTime(time)
        } else {
            val today = now.toLocalDate().atTime(time)
            if (today.isAfter(now)) today else today.plusDays(1)
        }
        return dt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
}
