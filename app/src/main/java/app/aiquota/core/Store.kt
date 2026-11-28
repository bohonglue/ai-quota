package app.aiquota.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * 存在手機本機（App 私有空間，不備份）：各家帳號的登入憑證、最近一次查到的額度、設定。
 */
class Store private constructor(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("ai_quota", Context.MODE_PRIVATE)

    private val _snapshots = MutableStateFlow(loadSnapshots())
    /** providerId -> 最近一次的額度 */
    val snapshots: StateFlow<Map<String, QuotaSnapshot>> = _snapshots.asStateFlow()

    private val _signedIn = MutableStateFlow(loadSignedIn())
    val signedIn: StateFlow<Set<String>> = _signedIn.asStateFlow()

    private val _notificationEnabled = MutableStateFlow(prefs.getBoolean(KEY_NOTIFY, true))
    val notificationEnabled: StateFlow<Boolean> = _notificationEnabled.asStateFlow()

    /** true = 常駐展開（排在通知列最上面、直接看到進度條）；false = 收合成一行，點一下展開 */
    private val _notificationExpanded = MutableStateFlow(prefs.getBoolean(KEY_EXPANDED, true))
    val notificationExpanded: StateFlow<Boolean> = _notificationExpanded.asStateFlow()

    // ---- 憑證 ----
    fun credentials(providerId: String): JSONObject? =
        prefs.getString("cred_$providerId", null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    @Synchronized
    fun saveCredentials(providerId: String, cred: JSONObject) {
        prefs.edit().putString("cred_$providerId", cred.toString()).apply()
        _signedIn.value = loadSignedIn()
    }

    @Synchronized
    fun signOut(providerId: String) {
        prefs.edit().remove("cred_$providerId").apply()
        _signedIn.value = loadSignedIn()
        _snapshots.value = _snapshots.value - providerId
        persistSnapshots()
    }

    private fun loadSignedIn(): Set<String> =
        Providers.all.map { it.id }.filter { prefs.contains("cred_$it") }.toSet()

    // ---- 額度快取 ----
    @Synchronized
    fun putSnapshot(s: QuotaSnapshot) {
        _snapshots.value = _snapshots.value + (s.providerId to s)
        persistSnapshots()
    }

    private fun persistSnapshots() {
        val o = JSONObject()
        _snapshots.value.forEach { (k, v) -> o.put(k, v.toJson()) }
        prefs.edit().putString(KEY_SNAPSHOTS, o.toString()).apply()
    }

    private fun loadSnapshots(): Map<String, QuotaSnapshot> {
        val raw = prefs.getString(KEY_SNAPSHOTS, null) ?: return emptyMap()
        return runCatching {
            val o = JSONObject(raw)
            o.keys().asSequence().associateWith { QuotaSnapshot.fromJson(o.getJSONObject(it)) }
        }.getOrDefault(emptyMap())
    }

    /** 已登入的 AI，依畫面順序，附上最近一次的額度 */
    fun visibleSnapshots(): List<Pair<QuotaProvider, QuotaSnapshot?>> {
        val ids = _signedIn.value
        return Providers.all.filter { it.id in ids }.map { it to _snapshots.value[it.id] }
    }

    // ---- 登入中的暫存（用瀏覽器登入時，App 可能被系統關掉） ----
    fun savePendingLogin(providerId: String, req: LoginRequest) =
        prefs.edit().putString("pending_$providerId", req.toJson().toString()).apply()

    fun pendingLogin(providerId: String): LoginRequest? =
        prefs.getString("pending_$providerId", null)?.let { runCatching { LoginRequest.fromJson(JSONObject(it)) }.getOrNull() }

    fun clearPendingLogin(providerId: String) = prefs.edit().remove("pending_$providerId").apply()

    // ---- 設定 ----
    fun setNotificationEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY_NOTIFY, on).apply()
        _notificationEnabled.value = on
    }

    fun setNotificationExpanded(on: Boolean) {
        prefs.edit().putBoolean(KEY_EXPANDED, on).apply()
        _notificationExpanded.value = on
    }

    companion object {
        private const val KEY_EXPANDED = "notify_expanded"
        private const val KEY_SNAPSHOTS = "snapshots"
        private const val KEY_NOTIFY = "notify"

        @Volatile private var instance: Store? = null
        fun get(context: Context): Store =
            instance ?: synchronized(this) { instance ?: Store(context).also { instance = it } }
    }
}
