package app.aiquota.login

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.aiquota.core.LoginRequest
import app.aiquota.core.Providers
import app.aiquota.core.QuotaProvider
import app.aiquota.core.Store
import app.aiquota.refresh.Refresher
import kotlinx.coroutines.launch

/**
 * App 內登入頁。開啟官方登入網址，登入完成時網頁會轉到 localhost，
 * 這裡把那個網址攔下來，取出授權碼換成 token（全程只在你的手機和官方伺服器之間）。
 */
class LoginActivity : ComponentActivity() {
    private lateinit var provider: QuotaProvider
    private lateinit var request: LoginRequest
    private var handled = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        provider = Providers.byId(intent.getStringExtra(EXTRA_PROVIDER).orEmpty()) ?: return finish()
        request = provider.newWebLogin()
        title = "登入 ${provider.name}"

        CookieManager.getInstance().removeAllCookies(null)
        val web = WebView(this)
        val spinner = ProgressBar(this).apply { isIndeterminate = true; visibility = android.view.View.GONE }
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            // Google 不允許在一般 WebView 裡登入，用手機版 Chrome 的識別字串
            userAgentString = CHROME_UA
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean =
                intercept(req.url)

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (intercept(Uri.parse(url))) view.stopLoading()
            }
        }
        setContentView(
            FrameLayout(this).apply {
                addView(web, ViewGroup.LayoutParams(-1, -1))
                addView(spinner, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
            },
        )
        web.loadUrl(request.authorizeUrl)
        this.spinner = spinner
        this.web = web
    }

    private var spinner: ProgressBar? = null
    private var web: WebView? = null

    private fun intercept(uri: Uri): Boolean {
        if (!uri.toString().startsWith(request.redirectUri)) return false
        if (handled) return true
        handled = true
        web?.visibility = android.view.View.INVISIBLE
        spinner?.visibility = android.view.View.VISIBLE
        lifecycleScope.launch {
            try {
                val cred = provider.finishWebLogin(uri, request)
                val store = Store.get(this@LoginActivity)
                store.saveCredentials(provider.id, cred)
                Refresher.refreshAll(applicationContext)
                setResult(Activity.RESULT_OK)
            } catch (e: Exception) {
                Toast.makeText(this@LoginActivity, e.message ?: "登入失敗", Toast.LENGTH_LONG).show()
            }
            finish()
        }
        return true
    }

    override fun onDestroy() {
        web?.destroy()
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
