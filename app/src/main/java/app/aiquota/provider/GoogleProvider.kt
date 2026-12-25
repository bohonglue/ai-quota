package app.aiquota.provider

import android.net.Uri
import app.aiquota.core.Http
import app.aiquota.core.HttpException
import app.aiquota.core.LoginExpiredException
import app.aiquota.core.LoginRequest
import app.aiquota.core.Pkce
import app.aiquota.core.QuotaProvider
import app.aiquota.core.QuotaSnapshot
import app.aiquota.core.QuotaWindow
import app.aiquota.core.optStringOrNull
import org.json.JSONObject
import java.time.OffsetDateTime
import kotlin.math.floor

/**
 * Google（Gemini / Google AI 方案）。
 *
 * 登入：用 Google 帳號授權，走 Google Antigravity 的 OAuth（和 quota-widget 同樣的做法）。
 * 額度：Antigravity 的 retrieveUserQuotaSummary，每一組模型各回傳「5 小時」與「每週」兩種額度。
 */
object GoogleProvider : QuotaProvider {
    override val id = "google"
    override val name = "Antigravity"
    override val color = 0xFF4C8DF6.toInt()
    override val loginHint = "用 Google 帳號登入，讀取 Google Antigravity 的用量（和 Gemini App 網頁上的用量是分開計算的）。"

    private const val CLIENT_ID = "1071006060591-tmhssin2h21lcre235vtolojh4g403ep.apps.googleusercontent.com"
    // Antigravity 桌面版內建的 client secret（安裝型 App 的 secret 不是機密）
    private const val CLIENT_SECRET = "GOCSPX-" + "K58FWR486LdLJ1mLB8sXC4z6qDAf"
    private const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
    private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
    private const val USERINFO_URL = "https://www.googleapis.com/oauth2/v2/userinfo?alt=json"
    private const val PROD = "https://cloudcode-pa.googleapis.com"
    private const val DAILY = "https://daily-cloudcode-pa.googleapis.com"
    private const val REDIRECT = "http://localhost:53683/oauth-callback"
    private const val AG_USER_AGENT =
        "antigravity/hub/2.32.1 (aidev_client; os_type=android; arch=arm64; cl=1021296516)"
    private const val LABEL_5H = "5 小時限制"
    private const val LABEL_WEEKLY = "每週上限"
    private val WINDOW_ORDER = listOf("5h", "weekly")
    private val SCOPES = listOf(
        "https://www.googleapis.com/auth/cloud-platform",
        "https://www.googleapis.com/auth/userinfo.email",
        "https://www.googleapis.com/auth/userinfo.profile",
        "https://www.googleapis.com/auth/cclog",
        "https://www.googleapis.com/auth/experimentsandconfigs",
        "https://www.googleapis.com/auth/aicode",
    )

    override fun newWebLogin(): LoginRequest {
        val verifier = Pkce.randomToken()
        val state = Pkce.randomToken(24)
        val url = Uri.parse(AUTH_URL).buildUpon()
            .appendQueryParameter("client_id", CLIENT_ID)
            .appendQueryParameter("redirect_uri", REDIRECT)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", SCOPES.joinToString(" "))
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent")
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", Pkce.challenge(verifier))
            .appendQueryParameter("code_challenge_method", "S256")
            .build().toString()
        return LoginRequest(url, REDIRECT, state, verifier)
    }

    override suspend fun finishWebLogin(callback: Uri, request: LoginRequest): JSONObject {
        callback.getQueryParameter("error")?.let { error("Google 授權失敗：$it") }
        require(callback.getQueryParameter("state") == request.state) { "登入驗證失敗，請再試一次" }
        val code = callback.getQueryParameter("code") ?: error("Google 沒有回傳授權碼")
        val res = try {
            JSONObject(
                Http.postForm(
                    TOKEN_URL,
                    mapOf(
                        "grant_type" to "authorization_code",
                        "code" to code,
                        "client_id" to CLIENT_ID,
                        "client_secret" to CLIENT_SECRET,
                        "redirect_uri" to request.redirectUri,
                        "code_verifier" to request.verifier,
                    ),
                ),
            )
        } catch (e: HttpException) {
            error("Google 登入失敗（${e.code}），請再試一次")
        }
        val access = res.optStringOrNull("access_token") ?: error("Google 沒有回傳 token")
        val refresh = res.optStringOrNull("refresh_token") ?: error("Google 沒有回傳 refresh token")
        val cred = JSONObject()
            .put("access_token", access)
            .put("refresh_token", refresh)
            .put("expires_at", System.currentTimeMillis() + res.optLong("expires_in", 3600) * 1000)
        runCatching {
            JSONObject(Http.get(USERINFO_URL, bearer(access))).optStringOrNull("email")
        }.getOrNull()?.let { cred.put("email", it) }
        return cred
    }

    private fun bearer(token: String) = mapOf("Authorization" to "Bearer $token")

    private suspend fun refresh(cred: JSONObject, save: (JSONObject) -> Unit): JSONObject {
        val refreshToken = cred.optStringOrNull("refresh_token")
            ?: throw LoginExpiredException("Google 登入已過期，請重新登入")
        val res = try {
            JSONObject(
                Http.postForm(
                    TOKEN_URL,
                    mapOf(
                        "grant_type" to "refresh_token",
                        "refresh_token" to refreshToken,
                        "client_id" to CLIENT_ID,
                        "client_secret" to CLIENT_SECRET,
                    ),
                ),
            )
        } catch (e: HttpException) {
            if (e.code == 400 || e.code == 401) throw LoginExpiredException("Google 登入已過期，請重新登入")
            throw e
        }
        val next = JSONObject(cred.toString())
            .put("access_token", res.optStringOrNull("access_token") ?: throw LoginExpiredException("Google 登入已過期，請重新登入"))
            .put("expires_at", System.currentTimeMillis() + res.optLong("expires_in", 3600) * 1000)
        res.optStringOrNull("refresh_token")?.let { next.put("refresh_token", it) }
        save(next)
        return next
    }

    override suspend fun fetch(credentials: JSONObject, save: (JSONObject) -> Unit): QuotaSnapshot {
        var cred = credentials
        if (System.currentTimeMillis() > cred.optLong("expires_at") - 2 * 60_000) cred = refresh(cred, save)

        suspend fun <T> withAuthRetry(block: suspend (String) -> T): T = try {
            block(cred.optString("access_token"))
        } catch (e: HttpException) {
            if (e.code != 401 && e.code != 403) throw e
            cred = refresh(cred, save)
            block(cred.optString("access_token"))
        }

        if (cred.optStringOrNull("project") == null || cred.optStringOrNull("plan") == null) {
            val (project, plan) = withAuthRetry { loadProject(it) }
            cred = JSONObject(cred.toString()).apply {
                if (project != null) put("project", project)
                if (plan != null) put("plan", plan)
            }
            save(cred)
        }
        val project = cred.optStringOrNull("project")
            ?: error("這個 Google 帳號還沒有 Gemini Code Assist / Antigravity 專案，請先在電腦上用 Antigravity 登入一次")
        val windows = withAuthRetry { fetchWindows(it, project) }
        if (windows.isEmpty()) error("Google 沒有回傳用量資料")
        return QuotaSnapshot(
            providerId = id,
            plan = cred.optStringOrNull("plan"),
            account = cred.optStringOrNull("email"),
            windows = windows,
            updatedAt = System.currentTimeMillis(),
        )
    }

    private suspend fun call(base: String, method: String, token: String, body: JSONObject): JSONObject =
        JSONObject(
            Http.postJson(
                "$base/v1internal:$method", body,
                bearer(token) + ("User-Agent" to AG_USER_AGENT),
            ),
        )

    private suspend fun loadProject(token: String): Pair<String?, String?> {
        val load = call(
            PROD, "loadCodeAssist", token,
            JSONObject().put("metadata", JSONObject().put("ideType", "ANTIGRAVITY")),
        )
        val tier = load.optJSONObject("paidTier") ?: load.optJSONObject("currentTier")
        val plan = tier?.optStringOrNull("name")
        val project = when (val p = load.opt("cloudaicompanionProject")) {
            is String -> p.takeIf { it.isNotBlank() }
            is JSONObject -> p.optStringOrNull("id")
            else -> null
        }
        return project to plan
    }

    private suspend fun fetchWindows(token: String, project: String): List<QuotaWindow> {
        return parseSummary(call(DAILY, "retrieveUserQuotaSummary", token, JSONObject().put("project", project)))
    }

    /**
     * 每一組模型（Gemini、Claude / GPT…）有自己的 5 小時與每週額度，互不影響，所以分開保留。
     */
    internal fun parseSummary(summary: JSONObject): List<QuotaWindow> {
        val groups = summary.optJSONArray("groups") ?: return emptyList()
        return (0 until groups.length()).mapNotNull { groups.optJSONObject(it) }.flatMap { g ->
            val name = groupName(g.optStringOrNull("displayName"))
            // 「Models within this group: Gemini Flash, Gemini Pro」
            val models = g.optStringOrNull("description")
                ?.takeIf { it.startsWith("Models within this group:") }
                ?.substringAfter(':')?.split(',')?.joinToString("、") { it.trim() }
            val buckets = g.optJSONArray("buckets")
            // 沒有剩餘數字或已停用的額度沒有東西可顯示，其他的全部保留
            val usable = (0 until (buckets?.length() ?: 0)).mapNotNull { buckets!!.optJSONObject(it) }
                .filter { !it.optBoolean("disabled") && it.has("remainingFraction") }
            usable.groupBy { it.optString("window").lowercase() }
                .toSortedMap(compareBy({ WINDOW_ORDER.indexOf(it).let { i -> if (i < 0) WINDOW_ORDER.size else i } }, { it }))
                .flatMap { (window, sameWindow) ->
                    // 同一種時間有好幾份時，ID 最短的是整組共用的（gemini-weekly），其餘是單一模型的
                    sameWindow.sortedBy { it.optString("bucketId").length }.mapIndexed { i, b ->
                        val title = b.optStringOrNull("displayName")
                        val base = when (window) {
                            "5h" -> LABEL_5H
                            "weekly" -> LABEL_WEEKLY
                            else -> title ?: window.ifEmpty { "其他額度" }
                        }
                        val label = if (i == 0) base else "$base · ${title ?: b.optString("bucketId")}"
                        // 剩餘的部分無條件捨去到整數，和 Antigravity 電腦版顯示的一樣
                        val left = floor(b.optDouble("remainingFraction", 1.0) * 100 + 1e-6).coerceIn(0.0, 100.0)
                        QuotaWindow(label, 100.0 - left, parseTime(b.optStringOrNull("resetTime")), name, models)
                    }
                }
        }
    }

    private fun groupName(displayName: String?): String = when (displayName?.lowercase()) {
        null -> "其他模型"
        "gemini models" -> "Gemini 模型"
        "claude and gpt models" -> "Claude / GPT 模型"
        else -> displayName
    }

    private fun parseTime(s: String?): Long? = s?.let {
        runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
            ?: it.toLongOrNull()?.let { n -> if (n < 10_000_000_000L) n * 1000 else n }
    }
}
