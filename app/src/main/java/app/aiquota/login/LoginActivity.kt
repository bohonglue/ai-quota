package app.aiquota.login

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.aiquota.MainActivity
import app.aiquota.core.LoginRequest
import app.aiquota.core.Providers
import app.aiquota.core.QuotaProvider
import app.aiquota.core.Store
import app.aiquota.refresh.Refresher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 登入頁，兩種方式：
 *
 * - 系統瀏覽器（Claude）：打開 Chrome 登入，登入完成後瀏覽器轉到 http://localhost:PORT/callback，
 *   由 [LoopbackServer] 接住，取出授權碼換成 token。可以沿用 Chrome 裡已登入的帳號。
 * - App 內網頁（Google）：WebView 載入登入頁，攔下轉到 localhost 的網址。
 *
 * 全程只在你的手機和官方伺服器之間，授權碼不會經過其他地方。
 */
class LoginActivity : ComponentActivity() {
    private lateinit var provider: QuotaProvider
    private lateinit var request: LoginRequest
    private var handled = false
    private var server: LoopbackServer? = null
    private var web: WebView? = null
    private var popup: WebView? = null
    private lateinit var root: FrameLayout
    private lateinit var spinner: ProgressBar
    private var status: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        provider = Providers.byId(intent.getStringExtra(EXTRA_PROVIDER).orEmpty()) ?: return finish()
        title = "登入 ${provider.name}"
        root = FrameLayout(this)
        spinner = ProgressBar(this).apply { isIndeterminate = true; visibility = View.GONE }
        setContentView(root)
        when {
            provider.webPageUrl != null -> startPageLogin()
            provider.useSystemBrowser -> startBrowserLogin()
            else -> startWebViewLogin()
        }
        root.addView(spinner, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
    }

    // ---------- 系統瀏覽器 + 本機回呼 ----------

    private fun startBrowserLogin() {
        request = provider.newWebLogin()
        val redirect = Uri.parse(request.redirectUri)
        val result = CompletableDeferred<Uri>()
        server = try {
            LoopbackServer(redirect.port, redirect.path ?: "/callback") { uri ->
                if (!result.isCompleted) result.complete(uri)
                // 等 token 換好再回應，讓瀏覽器顯示成功或失敗
                val ok = runBlocking { withTimeoutOrNull(30_000) { done.await() } }
                resultPage(ok)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "無法啟動登入（${e.message}），請改用「手動貼上授權碼」", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(64, 64, 64, 64)
        }
        status = TextView(this).apply {
            text = "已在瀏覽器打開 ${provider.name} 登入頁。\n\n登入並按「授權」後，會自動回到這裡。"
            textSize = 16f
            gravity = Gravity.CENTER
        }
        box.addView(status)
        box.addView(
            Button(this).apply {
                text = "重新打開登入頁"
                setOnClickListener { openBrowser() }
            },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = 48 },
        )
        box.addView(
            Button(this).apply {
                text = "取消"
                setOnClickListener { finish() }
            },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = 16 },
        )
        root.addView(box, ViewGroup.LayoutParams(-1, -1))
        openBrowser()

        lifecycleScope.launch {
            val uri = result.await()
            runOnUiThread { status?.text = "登入中…"; spinner.visibility = View.VISIBLE }
            finishLogin(uri)
        }
    }

    private val done = CompletableDeferred<Boolean>()

    private fun openBrowser() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(request.authorizeUrl)))
        } catch (e: Exception) {
            Toast.makeText(this, "找不到瀏覽器", Toast.LENGTH_LONG).show()
        }
    }

    private fun resultPage(ok: Boolean?): String {
        val (title, msg) = if (ok == true) {
            "登入成功" to "可以回到「AI 用量」App 了。"
        } else {
            "登入失敗" to "請回到「AI 用量」App 再試一次。"
        }
        return """<!doctype html><html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>$title</title></head>
            <body style="font-family:sans-serif;text-align:center;padding:48px 24px">
            <h2>$title</h2><p>$msg</p>
            <p><a href="intent://login#Intent;scheme=aiquota;package=app.aiquota;end"
              style="display:inline-block;padding:12px 24px;background:#3B5BDB;color:#fff;border-radius:24px;text-decoration:none">
              回到 AI 用量</a></p>
            <script>setTimeout(function(){location.href="intent://login#Intent;scheme=aiquota;package=app.aiquota;end"},600)</script>
            </body></html>""".trimIndent()
    }

    // ---------- App 內網頁 ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun newWebView(): WebView = WebView(this).apply {
        // Google 不允許在一般 WebView 裡登入，用手機版 Chrome 的識別字串
        app.aiquota.core.WebPageReader.configure(this)
        settings.apply {
            // 登入頁會用彈出視窗（例如「用 Google 登入」）
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean =
                intercept(req.url)

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (intercept(Uri.parse(url))) view.stopLoading()
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                val child = newWebView()
                popup?.let { root.removeView(it); it.destroy() }
                popup = child
                root.addView(child, ViewGroup.LayoutParams(-1, -1))
                (resultMsg.obj as WebView.WebViewTransport).webView = child
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                if (window == popup) {
                    root.removeView(window)
                    window.destroy()
                    popup = null
                }
            }
        }
    }

    private fun startWebViewLogin() {
        request = provider.newWebLogin()
        val w = newWebView()
        web = w
        root.addView(w, ViewGroup.LayoutParams(-1, -1))
        w.loadUrl(request.authorizeUrl)
    }

    private fun intercept(uri: Uri): Boolean {
        if (!::request.isInitialized) return false
        if (!uri.toString().startsWith(request.redirectUri)) return false
        if (handled) return true
        web?.visibility = View.INVISIBLE
        popup?.visibility = View.INVISIBLE
        spinner.visibility = View.VISIBLE
        lifecycleScope.launch { finishLogin(uri) }
        return true
    }

    // ---------- 網頁登入狀態（Gemini App） ----------

    private fun startPageLogin() {
        val w = newWebView()
        web = w
        val banner = TextView(this).apply {
            text = "登入 Google 帳號後，App 會自動打開「設定 → 用量限制」。\n" +
                "如果沒有自動跳過去，請自己點左上選單 →「設定與說明」→「用量限制」。"
            textSize = 13f
            setPadding(32, 20, 32, 20)
            setBackgroundColor(0xFFE8EEFF.toInt())
            setTextColor(0xFF1F2430.toInt())
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(banner, LinearLayout.LayoutParams(-1, -2))
        col.addView(w, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(col, ViewGroup.LayoutParams(-1, -1))
        w.loadUrl(provider.webPageUrl!!)
        lifecycleScope.launch {
            kotlinx.coroutines.delay(3000)
            while (!handled) {
                val target = popup ?: web ?: break
                val r = app.aiquota.core.WebPageReader.eval(target, provider.pageScript)
                if (r?.optBoolean("found") == true) {
                    val windows = provider.parsePage(r.optString("text"))
                    if (windows.isNotEmpty()) {
                        handled = true
                        CookieManager.getInstance().flush()
                        val store = Store.get(this@LoginActivity)
                        val url = r.optString("url")
                        store.saveCredentials(
                            provider.id,
                            org.json.JSONObject().put("usage_url", url.ifBlank { provider.webPageUrl }),
                        )
                        store.putSnapshot(
                            app.aiquota.core.QuotaSnapshot(
                                providerId = provider.id,
                                windows = windows,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                        Refresher.updateViews(applicationContext)
                        Toast.makeText(this@LoginActivity, "${provider.name} 已連結", Toast.LENGTH_SHORT).show()
                        finish()
                        break
                    }
                }
                kotlinx.coroutines.delay(1500)
            }
        }
    }

    // ---------- 共用 ----------

    private suspend fun finishLogin(uri: Uri) {
        if (handled) return
        handled = true
        try {
            val cred = provider.finishWebLogin(uri, request)
            Store.get(this).saveCredentials(provider.id, cred)
            done.complete(true)
            setResult(Activity.RESULT_OK)
            Toast.makeText(this, "${provider.name} 登入成功", Toast.LENGTH_SHORT).show()
            Refresher.refreshAll(applicationContext)
        } catch (e: Exception) {
            done.complete(false)
            Toast.makeText(this, e.message ?: "登入失敗", Toast.LENGTH_LONG).show()
        }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 從瀏覽器「回到 AI 用量」進來，畫面已經在這裡，不用做事
    }

    override fun onDestroy() {
        server?.close()
        popup?.destroy()
        web?.destroy()
        if (!done.isCompleted) done.complete(false)
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_PROVIDER = "provider"
        private const val CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun intent(context: Context, providerId: String) =
            Intent(context, LoginActivity::class.java).putExtra(EXTRA_PROVIDER, providerId)
    }
}
