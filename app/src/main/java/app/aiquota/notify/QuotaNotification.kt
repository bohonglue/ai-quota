package app.aiquota.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.aiquota.MainActivity
import app.aiquota.R
import app.aiquota.core.Store
import app.aiquota.core.TimeFormat
import app.aiquota.refresh.RefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 通知欄裡的常駐通知，兩種樣式：
 *
 * - 常駐展開：排在通知列最上面（Android 會自動展開最上面那則），直接看到每條額度的進度條與重設時間。
 * - 收合成一行：放在「靜音通知」區，只佔一行「Claude 3%·25%  Gemini 1%·4%」，點一下就地展開。
 *
 * Android 不允許 App 強制通知永遠展開，所以「常駐展開」是讓它排到最上面來達成。
 */
object QuotaNotification {
    /** 常駐展開用：一般重要性（但不響鈴、不震動、不跳出），會排在通知列上方 */
    private const val CHANNEL_TOP = "quota_top"
    /** 收合用：低重要性，放在靜音區 */
    private const val CHANNEL_COMPACT = "quota"
    private const val ID = 1

    fun createChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        fun channel(id: String, name: String, importance: Int, desc: String) =
            NotificationChannel(id, name, importance).apply {
                description = desc
                setShowBadge(false)
                enableVibration(false)
                enableLights(false)
                setSound(null, null)
            }
        nm.createNotificationChannel(
            channel(CHANNEL_TOP, "AI 額度（常駐展開）", NotificationManager.IMPORTANCE_DEFAULT, "排在通知列最上面，直接展開顯示用量"),
        )
        nm.createNotificationChannel(
            channel(CHANNEL_COMPACT, "AI 額度（收合）", NotificationManager.IMPORTANCE_LOW, "收合成一行，點一下展開"),
        )
    }

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun update(context: Context) {
        val store = Store.get(context)
        val items = store.visibleSnapshots()
        val nm = NotificationManagerCompat.from(context)
        if (!store.notificationEnabled.value || items.isEmpty() || !canPost(context)) {
            nm.cancel(ID)
            return
        }

        val expandedMode = store.notificationExpanded.value
        val collapsed = RemoteViews(context.packageName, R.layout.notif_collapsed)
        val expanded = RemoteViews(context.packageName, R.layout.notif_expanded)
        collapsed.removeAllViews(R.id.rows)
        expanded.removeAllViews(R.id.rows)

        var latest = 0L
        val oneLine = mutableListOf<String>()
        for ((provider, snap) in items) {
            latest = maxOf(latest, snap?.updatedAt ?: 0L)
            val windows = snap?.windows.orEmpty()

            // 收合：一行摘要
            val line = RemoteViews(context.packageName, R.layout.notif_line)
            line.setTextViewText(R.id.name, provider.name)
            line.setTextViewText(
                R.id.summary,
                when {
                    snap?.needsLogin == true -> "請重新登入"
                    windows.isEmpty() -> snap?.error ?: "讀取中…"
                    else -> windows.take(2).joinToString("  ·  ") { w ->
                        "${shortLabel(w.label)} ${TimeFormat.percent(w.usedPercent)}"
                    }
                },
            )
            if (expandedMode) collapsed.addView(R.id.rows, line)
            oneLine += "${provider.name} " + when {
                snap?.needsLogin == true -> "請重新登入"
                windows.isEmpty() -> "…"
                else -> windows.take(2).joinToString("·") { TimeFormat.percent(it.usedPercent) }
            }

            // 展開：標題 + 每條額度
            val header = RemoteViews(context.packageName, R.layout.notif_header)
            header.setTextViewText(R.id.name, provider.name)
            header.setTextViewText(
                R.id.detail,
                listOfNotNull(snap?.plan, snap?.error?.let { "⚠ $it" }).joinToString("  "),
            )
            expanded.addView(R.id.rows, header)
            for (w in windows) {
                val row = RemoteViews(context.packageName, R.layout.notif_row)
                row.setTextViewText(R.id.label, w.label)
                row.setTextViewText(R.id.reset, TimeFormat.reset(w.resetsAt))
                row.setTextViewText(R.id.percent, TimeFormat.percent(w.usedPercent))
                row.setProgressBar(R.id.bar, 100, w.usedPercent.coerceIn(0.0, 100.0).toInt().coerceAtLeast(1), false)
                if (Build.VERSION.SDK_INT >= 31) {
                    row.setColorStateList(R.id.bar, "setProgressTintList", ColorStateList.valueOf(provider.color))
                }
                expanded.addView(R.id.rows, row)
            }
        }
        if (!expandedMode) {
            val single = RemoteViews(context.packageName, R.layout.notif_single)
            single.setTextViewText(R.id.summary, oneLine.joinToString("    "))
            collapsed.addView(R.id.rows, single)
        }
        val updated = if (latest > 0) "更新於 ${TimeFormat.clock(latest)}" else ""
        expanded.setTextViewText(R.id.updated, updated)
        expanded.setViewVisibility(R.id.updated, if (updated.isEmpty()) View.GONE else View.VISIBLE)

        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val refresh = PendingIntent.getBroadcast(
            context, 1,
            Intent(context, NotificationActionReceiver::class.java).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val dismissed = PendingIntent.getBroadcast(
            context, 2,
            Intent(context, NotificationActionReceiver::class.java).setAction(ACTION_DISMISSED),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(context, if (expandedMode) CHANNEL_TOP else CHANNEL_COMPACT)
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(collapsed)
            .setCustomBigContentView(expanded)
            .setContentTitle("AI 額度")
            .setSubText(updated.ifEmpty { null })
            .setDeleteIntent(dismissed)
            .addAction(0, "重新整理", refresh)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        if (expandedMode) {
            // 點通知打開 App；排序往上，讓系統自動展開
            builder.setContentIntent(open)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setSortKey("0")
        } else {
            // 不設 contentIntent：點一下通知就在通知列裡展開，不會跳進 App
            builder.addAction(0, "開啟 App", open)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
        }
        val n = builder.build()
        try {
            // 換樣式時要換通道，先收掉舊的再發，才會套用新的位置
            if (lastMode != null && lastMode != expandedMode) nm.cancel(ID)
            lastMode = expandedMode
            nm.notify(ID, n)
        } catch (_: SecurityException) {
        }
    }

    @Volatile private var lastMode: Boolean? = null

    private fun shortLabel(label: String): String = when {
        label.startsWith("5 小時") || label.contains("5 小時") -> "5h"
        label.startsWith("每週") -> "週"
        else -> label
    }

    const val ACTION_REFRESH = "app.aiquota.action.REFRESH"
    const val ACTION_DISMISSED = "app.aiquota.action.DISMISSED"
}

/** 通知上的「重新整理」按鈕，以及被滑掉後自動重新放回去（要關掉請到 App 裡關） */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            QuotaNotification.ACTION_REFRESH -> RefreshWorker.refreshNow(context)
            QuotaNotification.ACTION_DISMISSED -> {
                val pending = goAsync()
                CoroutineScope(Dispatchers.Default).launch {
                    try {
                        QuotaNotification.update(context)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
