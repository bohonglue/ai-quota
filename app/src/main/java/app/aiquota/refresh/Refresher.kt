package app.aiquota.refresh

import android.content.Context
import app.aiquota.core.HttpException
import app.aiquota.core.LoginExpiredException
import app.aiquota.core.Providers
import app.aiquota.core.QuotaSnapshot
import app.aiquota.core.Store
import app.aiquota.notify.QuotaNotification
import app.aiquota.widget.QuotaWidget
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** 向每個已登入的 AI 查詢額度，存起來，再更新通知與桌面小工具 */
object Refresher {
    private val mutex = Mutex()

    suspend fun refreshAll(context: Context) = mutex.withLock {
        val store = Store.get(context)
        coroutineScope {
            Providers.all
                .filter { store.credentials(it.id) != null }
                .map { p ->
                    async {
                        val cred = store.credentials(p.id) ?: return@async
                        val previous = store.snapshots.value[p.id]
                        val result = try {
                            p.fetch(cred) { store.saveCredentials(p.id, it) }
                        } catch (e: LoginExpiredException) {
                            failed(p.id, previous, e.message ?: "請重新登入", needsLogin = true)
                        } catch (e: HttpException) {
                            failed(p.id, previous, "伺服器回應 ${e.code}")
                        } catch (e: IOException) {
                            failed(p.id, previous, "網路連線失敗")
                        } catch (e: Exception) {
                            failed(p.id, previous, e.message ?: e.javaClass.simpleName)
                        }
                        // 使用者在查詢途中登出了，就不要再寫回去
                        if (store.credentials(p.id) != null) store.putSnapshot(result)
                    }
                }.awaitAll()
        }
        updateViews(context)
    }

    suspend fun updateViews(context: Context) {
        QuotaNotification.update(context)
        runCatching { QuotaWidget().updateAll(context) }
    }

    private fun failed(id: String, previous: QuotaSnapshot?, message: String, needsLogin: Boolean = false) =
        (previous ?: QuotaSnapshot(providerId = id)).copy(error = message, needsLogin = needsLogin)
}
