package app.aiquota.core

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * 在背景開一個看不見的網頁（共用 App 內登入的 cookie），反覆執行腳本直到找到要的內容。
 * 腳本要回傳 JSON 字串：{found, login, url, text}。
 */
object WebPageReader {
    const val CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(web: WebView) {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            userAgentString = CHROME_UA
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
    }

    /** 回傳最後一次腳本結果；逾時回傳 null */
    suspend fun read(context: Context, url: String, script: String, timeoutMs: Long = 40_000): JSONObject? =
        withContext(Dispatchers.Main) {
            val web = WebView(context)
            configure(web)
            web.webViewClient = WebViewClient()
            // 沒有放進畫面，給它一個手機大小，網頁才會正常排版
            web.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY),
            )
            web.layout(0, 0, 1080, 2340)
            var last: JSONObject? = null
            var loginTicks = 0
            try {
                withTimeoutOrNull(timeoutMs) {
                    web.loadUrl(url)
                    delay(2500)
                    while (true) {
                        val r = eval(web, script)
                        last = r ?: last
                        if (r?.optBoolean("found") == true) break
                        if (r?.optBoolean("login") == true && ++loginTicks >= 3) break
                        delay(1500)
                    }
                }
            } finally {
                web.stopLoading()
                web.destroy()
            }
            last
        }

    suspend fun eval(web: WebView, script: String): JSONObject? = suspendCancellableCoroutine { c ->
        web.evaluateJavascript(script) { v -> c.resume(decode(v)) }
    }

    /** evaluateJavascript 回傳的是 JSON 編碼過的字串 */
    fun decode(v: String?): JSONObject? = runCatching {
        if (v == null || v == "null") return@runCatching null
        JSONObject(JSONArray("[$v]").getString(0))
    }.getOrNull()
}
