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

/**
 * Claude（claude.ai Pro / Max 方案）。
 *
 * 登入：和 Claude Code 一樣的 OAuth（PKCE）流程，用你的 Claude 帳號授權。
 * 額度：Claude Code 的 `/usage` 用的同一個 API，回傳 5 小時與每週的使用率。
 * 只讀用量，不會用你的帳號送出任何對話。
 */
object ClaudeProvider : QuotaProvider {
    override val id = "claude"
    override val name = "Claude"
    override val color = 0xFFD97757.toInt()
    override val loginHint = "用 Claude 帳號登入（和 Claude Code 相同的授權方式），只讀取用量。"
    override val supportsBrowserLogin = true
    override val useSystemBrowser = true

    /** 這個 API 查太勤會回 429，所以比其他家慢一點 */
    override val autoRefreshMs = 5 * 60_000L

    private const val CLIENT_ID = "9d1c250a-e61b-44d9-88ed-5944d1962f5e"
    private const val AUTHORIZE_URL = "https://claude.com/cai/oauth/authorize"
    private const val TOKEN_URL = "https://platform.claude.com/v1/oauth/token"
    private const val MANUAL_REDIRECT = "https://platform.claude.com/oauth/code/callback"
    private const val LOOPBACK_REDIRECT = "http://localhost:54545/callback"
    private const val API = "https://api.anthropic.com"
    private const val BETA = "oauth-2025-04-20"
    private const val SCOPES = "user:profile user:inference"

    override fun newWebLogin() = newLogin(LOOPBACK_REDIRECT)
    override fun newBrowserLogin() = newLogin(MANUAL_REDIRECT)

    private fun newLogin(redirect: String): LoginRequest {
        val verifier = Pkce.randomToken()
        val state = Pkce.randomToken()
        val url = Uri.parse(AUTHORIZE_URL).buildUpon()
            .appendQueryParameter("code", "true")
            .appendQueryParameter("client_id", CLIENT_ID)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", redirect)
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("code_challenge", Pkce.challenge(verifier))
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .build().toString()
        return LoginRequest(url, redirect, state, verifier)
    }

    override suspend fun finishWebLogin(callback: Uri, request: LoginRequest): JSONObject {
        callback.getQueryParameter("error")?.let { error("Claude 授權失敗：$it") }
        require(callback.getQueryParameter("state") == request.state) { "登入驗證失敗，請再試一次" }
        val code = callback.getQueryParameter("code") ?: error("Claude 沒有回傳授權碼")
        return exchange(code, request)
    }

    /** 瀏覽器登入完成後，頁面會顯示「授權碼#state」，使用者整段貼上 */
    override suspend fun finishBrowserLogin(pasted: String, request: LoginRequest): JSONObject {
        val text = pasted.trim()
        val code = text.substringBefore('#')
        val state = text.substringAfter('#', request.state)
        require(code.isNotBlank()) { "請貼上授權碼" }
        require(state == request.state) { "授權碼和這次登入不符，請重新按一次登入" }
        return exchange(code, request)
    }

    private suspend fun exchange(code: String, request: LoginRequest): JSONObject {
        val body = JSONObject()
            .put("grant_type", "authorization_code")
            .put("code", code)
            .put("redirect_uri", request.redirectUri)
            .put("client_id", CLIENT_ID)
            .put("code_verifier", request.verifier)
            .put("state", request.state)
        val res = try {
            JSONObject(Http.postJson(TOKEN_URL, body))
        } catch (e: HttpException) {
            error("Claude 登入失敗（${e.code}），請再試一次")
        }
        return credentialsFrom(res, previous = null)
    }

    private fun credentialsFrom(res: JSONObject, previous: JSONObject?): JSONObject {
        val access = res.optStringOrNull("access_token") ?: error("Claude 沒有回傳 token")
        val cred = JSONObject(previous?.toString() ?: "{}")
            .put("access_token", access)
            .put("expires_at", System.currentTimeMillis() + res.optLong("expires_in", 3600) * 1000)
        res.optStringOrNull("refresh_token")?.let { cred.put("refresh_token", it) }
        res.optJSONObject("account")?.optStringOrNull("email_address")?.let { cred.put("email", it) }
        return cred
    }

    private suspend fun refresh(cred: JSONObject, save: (JSONObject) -> Unit): JSONObject {
        val refreshToken = cred.optStringOrNull("refresh_token")
            ?: throw LoginExpiredException("Claude 登入已過期，請重新登入")
        val body = JSONObject()
            .put("grant_type", "refresh_token")
            .put("refresh_token", refreshToken)
            .put("client_id", CLIENT_ID)
            .put("scope", SCOPES)
        val res = try {
            JSONObject(Http.postJson(TOKEN_URL, body))
        } catch (e: HttpException) {
            if (e.code in 400..403) throw LoginExpiredException("Claude 登入已過期，請重新登入")
            throw e
        }
        return credentialsFrom(res, cred).also(save)
    }

    override suspend fun fetch(credentials: JSONObject, save: (JSONObject) -> Unit): QuotaSnapshot {
        var cred = credentials
        if (System.currentTimeMillis() > cred.optLong("expires_at") - 5 * 60_000) {
            cred = refresh(cred, save)
        }
        val usage = try {
            getUsage(cred)
        } catch (e: HttpException) {
            if (e.code != 401) throw e
            cred = refresh(cred, save)
            getUsage(cred)
        }
        if (cred.optStringOrNull("plan") == null) {
            runCatching { loadProfile(cred) }.getOrNull()?.let { (email, plan) ->
                cred = JSONObject(cred.toString()).apply {
                    if (email != null) put("email", email)
                    if (plan != null) put("plan", plan)
                }
                save(cred)
            }
        }
        return QuotaSnapshot(
            providerId = id,
            plan = cred.optStringOrNull("plan"),
            account = cred.optStringOrNull("email"),
            windows = parseUsage(usage),
            updatedAt = System.currentTimeMillis(),
        )
    }

    private suspend fun getUsage(cred: JSONObject): JSONObject = JSONObject(
        Http.get("$API/api/oauth/usage", authHeaders(cred)),
    )

    private fun authHeaders(cred: JSONObject) = mapOf(
        "Authorization" to "Bearer ${cred.optString("access_token")}",
        "anthropic-beta" to BETA,
    )

    /** 回傳 email 與方案名稱（Pro / Max） */
    private suspend fun loadProfile(cred: JSONObject): Pair<String?, String?> {
        val o = JSONObject(Http.get("$API/api/oauth/profile", authHeaders(cred)))
        val email = o.optJSONObject("account")?.optStringOrNull("email")
        val org = o.optJSONObject("organization")
        val type = org?.optStringOrNull("organization_type").orEmpty()
        val plan = when {
            o.optJSONObject("account")?.optBoolean("has_claude_max") == true || "max" in type -> "Max"
            o.optJSONObject("account")?.optBoolean("has_claude_pro") == true || "pro" in type -> "Pro"
            "team" in type -> "Team"
            "enterprise" in type -> "Enterprise"
            else -> null
        }
        return email to plan
    }

    private fun parseUsage(o: JSONObject): List<QuotaWindow> {
        fun window(key: String, label: String, onlyIfUsed: Boolean = false): QuotaWindow? {
            val w = o.optJSONObject(key) ?: return null
            if (!w.has("utilization") || w.isNull("utilization")) return null
            val used = w.optDouble("utilization", 0.0)
            if (onlyIfUsed && used <= 0.0) return null
            return QuotaWindow(label, used, parseTime(w.optStringOrNull("resets_at")))
        }
        return listOfNotNull(
            window("five_hour", "5 小時限制"),
            window("seven_day", "每週 · 所有模型"),
            window("seven_day_opus", "每週 · Opus", onlyIfUsed = true),
            window("seven_day_sonnet", "每週 · Sonnet", onlyIfUsed = true),
        )
    }

    private fun parseTime(s: String?): Long? =
        s?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
}
