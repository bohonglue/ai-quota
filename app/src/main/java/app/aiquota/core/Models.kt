package app.aiquota.core

import org.json.JSONArray
import org.json.JSONObject

/** 一條額度，例如「5 小時限制 3%，下午 8:50 重設」 */
data class QuotaWindow(
    val label: String,
    /** 已使用百分比 0–100 */
    val usedPercent: Double,
    /** 重設時間（epoch 毫秒），不知道就是 null */
    val resetsAt: Long?,
    /** 這條額度屬於哪一組模型；這家 AI 沒有分組就是 null */
    val group: String? = null,
    /** 這一組包含哪些模型，例如「Gemini Flash、Gemini Pro」 */
    val models: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("label", label)
        .put("used", usedPercent)
        .put("reset", resetsAt ?: JSONObject.NULL)
        .put("group", group ?: JSONObject.NULL)
        .put("models", models ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject) = QuotaWindow(
            label = o.optString("label"),
            usedPercent = o.optDouble("used", 0.0),
            resetsAt = if (o.isNull("reset")) null else o.optLong("reset"),
            group = o.optStringOrNull("group"),
            models = o.optStringOrNull("models"),
        )
    }
}

/** 某個 AI 最近一次查到的額度 */
data class QuotaSnapshot(
    val providerId: String,
    val plan: String? = null,
    val account: String? = null,
    val windows: List<QuotaWindow> = emptyList(),
    val updatedAt: Long = 0L,
    /** 最近一次更新失敗的原因；windows 仍保留上一次成功的資料 */
    val error: String? = null,
    /** true 代表登入失效，需要重新登入 */
    val needsLogin: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", providerId)
        .put("plan", plan ?: JSONObject.NULL)
        .put("account", account ?: JSONObject.NULL)
        .put("windows", JSONArray(windows.map { it.toJson() }))
        .put("updated", updatedAt)
        .put("error", error ?: JSONObject.NULL)
        .put("needsLogin", needsLogin)

    companion object {
        fun fromJson(o: JSONObject): QuotaSnapshot {
            val arr = o.optJSONArray("windows") ?: JSONArray()
            return QuotaSnapshot(
                providerId = o.optString("id"),
                plan = o.optStringOrNull("plan"),
                account = o.optStringOrNull("account"),
                windows = (0 until arr.length()).map { QuotaWindow.fromJson(arr.getJSONObject(it)) },
                updatedAt = o.optLong("updated"),
                error = o.optStringOrNull("error"),
                needsLogin = o.optBoolean("needsLogin"),
            )
        }
    }
}

/** 登入失效（refresh token 被撤銷等），要請使用者重新登入 */
class LoginExpiredException(message: String) : Exception(message)

fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
