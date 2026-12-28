package app.aiquota.refresh

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.aiquota.notify.QuotaNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 掛著常駐通知的前景服務：螢幕亮著時每幾分鐘自動更新，螢幕一亮就先補上舊的，螢幕關掉就停。
 * Android 的背景排程最短只能 15 分鐘，要更勤快只能這樣做。
 */
class AutoRefreshService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) startLoop() else stopLoop()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }
        ContextCompat.registerReceiver(this, screen, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(
                this, QuotaNotification.ID, QuotaNotification.build(this),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        } catch (_: IllegalStateException) {
            // 被系統關掉後在背景重新啟動，有些情況不准回到前景；下次打開 App 會再啟動
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        if (!QuotaNotification.shouldShow(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (isScreenOn()) startLoop()
        return START_STICKY
    }

    private fun isScreenOn() = getSystemService(PowerManager::class.java).isInteractive

    private fun startLoop() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive && isScreenOn()) {
                // 手機剛醒來時網路常常還沒接上，等一下就再試
                val online = Refresher.isOnline(this@AutoRefreshService)
                if (online) Refresher.refreshDue(this@AutoRefreshService)
                delay(if (online) RefreshPolicy.TICK_MS else OFFLINE_RETRY_MS)
            }
        }
    }

    private fun stopLoop() {
        loop?.cancel()
        loop = null
    }

    override fun onDestroy() {
        running = false
        unregisterReceiver(screen)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val OFFLINE_RETRY_MS = 5_000L

        @Volatile private var running = false

        /** 有常駐通知就開著，沒有就關掉 */
        fun sync(context: Context) {
            val intent = Intent(context, AutoRefreshService::class.java)
            if (!QuotaNotification.shouldShow(context)) {
                context.stopService(intent)
            } else if (!running) {
                try {
                    ContextCompat.startForegroundService(context, intent)
                } catch (_: IllegalStateException) {
                    // App 在背景時系統可能不准啟動；15 分鐘的排程仍會更新
                }
            }
        }
    }
}
