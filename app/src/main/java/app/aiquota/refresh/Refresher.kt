package app.aiquota.refresh

import android.content.Context
import android.net.ConnectivityManager
import androidx.glance.appwidget.updateAll
import app.aiquota.core.HttpException
import app.aiquota.core.LoginExpiredException
import app.aiquota.core.Providers
import app.aiquota.core.QuotaProvider
import app.aiquota.core.QuotaSnapshot
import app.aiquota.core.Store
import app.aiquota.notify.QuotaNotification
import app.aiquota.widget.QuotaWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** 向每個已登入的 AI 查詢額度，存起來，再更新通知與桌面小工具 */
object Refresher {
    /**
     * 查詢在這裡執行，不跟著畫面或背景工作一起被取消：
     * 換新 token 換到一半被中斷的話，舊 token 已失效，會變成要重新登入。
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 每家 AI 各自排隊，網頁讀得慢的不會擋住其他家 */
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val notBefore = ConcurrentHashMap<String, Long>()
    private val viewsLock = Mutex()

    /** 全部立刻重新查詢（使用者按了重新整理） */
    suspend fun refreshAll(context: Context) = refresh(context) { _, _ -> true }

    /** 只更新夠舊的；[maxAge] 沒給就用各家 AI 自己的更新間隔 */
    suspend fun refreshDue(context: Context, maxAge: Long? = null) {
        if (!isOnline(context)) return
        refresh(context) { p, snapshot ->
            RefreshPolicy.isDue(
                now = System.currentTimeMillis(),
                updatedAt = snapshot?.updatedAt ?: 0L,
                maxAge = maxAge ?: p.autoRefreshMs,
                notBefore = notBefore[p.id] ?: 0L,
            )
        }
    }

    fun isOnline(context: Context): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null

    private suspend fun refresh(context: Context, wanted: (QuotaProvider, QuotaSnapshot?) -> Boolean) {
        val app = context.applicationContext
        val store = Store.get(app)
        Providers.all.map { p ->
            scope.async {
                val updated = locks.getOrPut(p.id) { Mutex() }.withLock {
                    // 排隊時可能已經有人更新過，輪到自己時才判斷
                    val needed = store.credentials(p.id) != null && wanted(p, store.snapshots.value[p.id])
                    if (needed) fetch(p, store)
                    needed
                }
                if (updated) updateViews(app)
            }
        }.awaitAll()
    }

    private suspend fun fetch(p: QuotaProvider, store: Store) {
        val cred = store.credentials(p.id) ?: return
        val previous = store.snapshots.value[p.id]
        var rateLimited = false
        val result = try {
            p.fetch(cred) { store.saveCredentials(p.id, it) }
        } catch (e: LoginExpiredException) {
            failed(p.id, previous, e.message ?: "請重新登入", needsLogin = true)
        } catch (e: HttpException) {
            rateLimited = e.code == 429
            failed(p.id, previous, if (rateLimited) "查詢太頻繁，稍後會自動再試" else "伺服器回應 ${e.code}")
        } catch (e: IOException) {
            failed(p.id, previous, "網路連線失敗")
        } catch (e: Exception) {
            failed(p.id, previous, e.message ?: e.javaClass.simpleName)
        }
        notBefore[p.id] = RefreshPolicy.notBefore(System.currentTimeMillis(), result, rateLimited)
        // 使用者在查詢途中登出了，就不要再寫回去
        if (store.credentials(p.id) != null) store.putSnapshot(result)
    }

    suspend fun updateViews(context: Context) = viewsLock.withLock {
        QuotaNotification.update(context)
        runCatching { QuotaWidget().updateAll(context) }
        StaleAlarm.schedule(context)
    }

    private fun failed(id: String, previous: QuotaSnapshot?, message: String, needsLogin: Boolean = false) =
        (previous ?: QuotaSnapshot(providerId = id)).copy(error = message, needsLogin = needsLogin)
}
