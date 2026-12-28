package app.aiquota.notify

import android.Manifest
import android.app.Notification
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
import app.aiquota.core.QuotaGroup
import app.aiquota.core.QuotaStatus
import app.aiquota.core.QuotaWindow
import app.aiquota.core.Store
import app.aiquota.core.TimeFormat
import app.aiquota.core.grouped
import app.aiquota.core.isStale
import app.aiquota.core.isUsedUp
import app.aiquota.core.plainLabel
import app.aiquota.refresh.AutoRefreshService
import app.aiquota.refresh.RefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 通知欄裡的常駐通知：收合時只佔一行「已用　Claude 25%   Gemini 4%」，
 * 點一下就在通知列展開，看到每條額度的進度條與重設時間。
 * 有分組的 AI（Antigravity）每組只列目前最卡的那一條，才放得進通知的高度。
 */
object QuotaNotification {
    private const val CHANNEL = "quota"
    const val ID = 1

    fun createChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.deleteNotificationChannel("quota_top") // 舊版「常駐展開」用的通道
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "AI 用量", NotificationManager.IMPORTANCE_LOW).apply {
                description = "收合成一行，點一下展開"
                setShowBadge(false)
                enableVibration(false)
                enableLights(false)
                setSound(null, null)
            },
        )
    }

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun shouldShow(context: Context): Boolean {
        val store = Store.get(context)
        return store.notificationEnabled.value && store.visibleSnapshots().isNotEmpty() && canPost(context)
    }

    /** 更新通知，並讓自動更新的服務跟著通知開或關 */
    fun update(context: Context) {
        AutoRefreshService.sync(context)
        val nm = NotificationManagerCompat.from(context)
        if (!shouldShow(context)) {
            nm.cancel(ID)
            return
        }
        try {
            nm.notify(ID, build(context))
        } catch (_: SecurityException) {
        }
    }

    fun build(context: Context): Notification {
        val items = Store.get(context).visibleSnapshots()

        val collapsed = RemoteViews(context.packageName, R.layout.notif_collapsed)
        val expanded = RemoteViews(context.packageName, R.layout.notif_expanded)
        collapsed.removeAllViews(R.id.rows)
        expanded.removeAllViews(R.id.rows)

        var latest = 0L
        val oneLine = mutableListOf<String>()
        for ((provider, snap) in items) {
            latest = maxOf(latest, snap?.updatedAt ?: 0L)
            val windows = snap?.windows.orEmpty()

            val groups = windows.grouped().filter { it.name != null }

            oneLine += "${provider.name} " + when {
                snap?.needsLogin == true -> "請重新登入"
                windows.isEmpty() -> "…"
                groups.isNotEmpty() -> groups.joinToString("·") {
                    used(it)
                }
                else -> used(windows.grouped().first())
            } + if (snap?.isStale() == true && !snap.needsLogin) "（${TimeFormat.clock(snap.updatedAt)}）" else ""

            // 展開：每條額度一行「Claude  5 小時 ▬▬▬ 已用 64%  20:50」，三家 AI 也放得下
            if (windows.isEmpty() || snap?.needsLogin == true) {
                val msg = RemoteViews(context.packageName, R.layout.notif_msg)
                msg.setTextViewText(R.id.name, provider.name)
                msg.setTextViewText(
                    R.id.message,
                    if (snap?.needsLogin == true) "請重新登入" else snap?.error ?: "讀取中…",
                )
                expanded.addView(R.id.rows, msg)
                continue
            }
            val warn = if (snap?.error != null || snap?.isStale() == true) " ⚠" else ""
            val rows = if (groups.isEmpty()) {
                windows.mapIndexed { i, w -> Triple(if (i == 0) provider.name + warn else "", shortLabel(w), w) }
            } else {
                groups.mapIndexed { i, g ->
                    Triple(if (i == 0) provider.name + warn else "", shortGroup(g.name), g.tightest() ?: g.windows.first())
                }
            }
            rows.forEach { (name, label, w) ->
                val row = RemoteViews(context.packageName, R.layout.notif_row)
                row.setTextViewText(R.id.name, name)
                row.setTextViewText(R.id.label, label)
                row.setTextViewText(R.id.reset, TimeFormat.resetCompact(w.resetsAt))
                row.setTextViewText(R.id.percent, if (w.isUsedUp) "用完" else "已用 ${TimeFormat.percent(w.usedPercent)}")
                row.setProgressBar(R.id.bar, 100, w.usedPercent.coerceIn(0.0, 100.0).roundToInt(), false)
                if (Build.VERSION.SDK_INT >= 31) {
                    row.setColorStateList(R.id.bar, "setProgressTintList", ColorStateList.valueOf(provider.color))
                }
                expanded.addView(R.id.rows, row)
            }
        }
        val single = RemoteViews(context.packageName, R.layout.notif_single)
        single.setTextViewText(R.id.summary, "已用　" + oneLine.joinToString("   "))
        collapsed.addView(R.id.rows, single)
        val updated = if (latest > 0) "更新於 ${TimeFormat.clock(latest)}" else ""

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

        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(collapsed)
            .setCustomBigContentView(expanded)
            .setContentTitle("AI 用量")
            .setSubText(updated.ifEmpty { null })
            .setDeleteIntent(dismissed)
            .addAction(0, "重新整理", refresh)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            // 不設 contentIntent：點一下通知就在通知列裡展開，不會跳進 App
            .addAction(0, "開啟 App", open)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun shortGroup(name: String?): String =
        name.orEmpty().removeSuffix(" 模型").substringBefore(" / ")

    private fun used(group: QuotaGroup): String =
        if (group.status() == QuotaStatus.OUT) "用完" else TimeFormat.percent(group.tightest()?.usedPercent ?: 0.0)

    private fun shortLabel(w: QuotaWindow): String =
        w.plainLabel.removePrefix("這週的 ").removePrefix("這 ")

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
