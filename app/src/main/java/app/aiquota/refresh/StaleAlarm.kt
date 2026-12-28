package app.aiquota.refresh

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.aiquota.core.STALE_MS
import app.aiquota.core.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 小工具和通知畫好之後不會自己變，所以在數字變得太舊的那一刻重畫一次，並順便重新查詢。
 * 用不會喚醒手機的鬧鐘：手機睡著時不動作，醒來才補做，不耗電。
 */
class StaleAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        RefreshWorker.refreshDue(context)
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                Refresher.updateViews(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** 排在下一個會變舊的時間點；沒有就取消 */
        fun schedule(context: Context) {
            val now = System.currentTimeMillis()
            val next = Store.get(context).visibleSnapshots()
                .mapNotNull { it.second?.updatedAt?.plus(STALE_MS) }
                .filter { it > now }
                .minOrNull()
            val am = context.getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(
                context, 0, Intent(context, StaleAlarm::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            if (next == null) am.cancel(pi) else am.set(AlarmManager.RTC, next, pi)
        }
    }
}
