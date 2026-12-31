package app.aiquota.core

import android.net.Uri
import org.json.JSONObject

/** 一次登入流程的暫存資料（PKCE） */
data class LoginRequest(
    val authorizeUrl: String,
    val redirectUri: String,
    val state: String,
    val verifier: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("url", authorizeUrl).put("redirect", redirectUri)
        .put("state", state).put("verifier", verifier)

    companion object {
        fun fromJson(o: JSONObject) = LoginRequest(
            o.getString("url"), o.getString("redirect"), o.getString("state"), o.getString("verifier"),
        )
    }
}

/**
 * 一家 AI 服務。要加新的 AI：寫一個新的 QuotaProvider，再加進 [Providers.all]。
 *
 * 帳號憑證以 JSONObject 存在 [Store]，內容由各 provider 自己決定。
 */
interface QuotaProvider {
    val id: String
    val name: String
    /** 品牌色（ARGB），用在進度條 */
    val color: Int
    /** 登入前顯示的說明 */
    val loginHint: String

    /** 螢幕亮著時多久自動更新一次。要比 [STALE_MS] 短，不然數字會一直被標成太舊 */
    val autoRefreshMs: Long get() = 2 * 60_000L

    /** App 內網頁登入：開這個網址，等網頁轉到 [LoginRequest.redirectUri] 時攔下來 */
    fun newWebLogin(): LoginRequest

    /** 攔到登入完成的網址後，用授權碼換 token，回傳要儲存的憑證 */
    suspend fun finishWebLogin(callback: Uri, request: LoginRequest): JSONObject

    /**
     * true = 用手機的瀏覽器（Chrome）登入：App 在手機上開一個只給本機用的小伺服器接收登入結果。
     * 沿用瀏覽器裡已登入的帳號，也支援 Google 登入、密碼管理員。
     * false = 在 App 內的網頁登入。
     */
    val useSystemBrowser: Boolean get() = false

    /**
     * 不是 OAuth，而是用網頁登入狀態讀取：App 內網頁打開這個網址，使用者登入後，
     * 由 [pageScript] 找到用量頁並讀出文字，再交給 [parsePage]。
     */
    val webPageUrl: String? get() = null
    val pageScript: String get() = ""
    fun parsePage(text: String): List<QuotaWindow> = emptyList()

    /** 登出時要額外清掉的東西（例如網頁 cookie） */
    fun onSignOut() {}

    /** 是否支援「用手機瀏覽器登入，再貼上授權碼」 */
    val supportsBrowserLogin: Boolean get() = false
    fun newBrowserLogin(): LoginRequest = throw UnsupportedOperationException()
    suspend fun finishBrowserLogin(pasted: String, request: LoginRequest): JSONObject =
        throw UnsupportedOperationException()

    /**
     * 查詢額度。[save] 用來在 token 更新後存回新的憑證。
     * 登入失效時丟 [LoginExpiredException]。
     */
    suspend fun fetch(credentials: JSONObject, save: (JSONObject) -> Unit): QuotaSnapshot
}

/** 所有支援的 AI，順序就是畫面上的順序 */
object Providers {
    val all: List<QuotaProvider> = listOf(
        app.aiquota.provider.ClaudeProvider,
        app.aiquota.provider.GeminiAppProvider,
        app.aiquota.provider.GoogleProvider,
    )

    fun byId(id: String): QuotaProvider? = all.firstOrNull { it.id == id }
}
