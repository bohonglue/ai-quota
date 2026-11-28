package app.aiquota.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.aiquota.MainActivity
import app.aiquota.core.QuotaProvider
import app.aiquota.core.QuotaSnapshot
import app.aiquota.core.Store
import app.aiquota.core.TimeFormat
import app.aiquota.refresh.RefreshWorker

/** 桌面小工具：每個 AI 一區，每條額度一條進度條 */
class QuotaWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = Store.get(context)
        provideContent {
            // 讀取 state 讓資料更新時自動重畫
            val snaps by store.snapshots.collectAsState()
            val signed by store.signedIn.collectAsState()
            GlanceTheme {
                Content(store.visibleSnapshots().filter { it.first.id in signed }.map { (p, _) -> p to snaps[p.id] })
            }
        }
    }
}

class QuotaWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuotaWidget()
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        RefreshWorker.refreshNow(context)
    }
}

@Composable
private fun Content(items: List<Pair<QuotaProvider, QuotaSnapshot?>>) {
    val textColor = GlanceTheme.colors.onSurface
    val subColor = GlanceTheme.colors.onSurfaceVariant
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(20.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .clickable(actionStartActivity<MainActivity>()),
    ) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "AI 額度",
                style = TextStyle(color = textColor, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                modifier = GlanceModifier.defaultWeight(),
            )
            val latest = items.maxOfOrNull { it.second?.updatedAt ?: 0L } ?: 0L
            Text(
                if (latest > 0) "${TimeFormat.clock(latest)} ⟳" else "⟳",
                style = TextStyle(color = subColor, fontSize = 12.sp),
                modifier = GlanceModifier.clickable(actionRunCallback<RefreshAction>()),
            )
        }
        if (items.isEmpty()) {
            Spacer(GlanceModifier.height(8.dp))
            Text("點這裡打開 App 登入", style = TextStyle(color = subColor, fontSize = 13.sp))
            return@Column
        }
        LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
            items.forEach { (provider, snap) ->
                item {
                    Column(modifier = GlanceModifier.fillMaxWidth().padding(top = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                provider.name,
                                style = TextStyle(color = textColor, fontSize = 13.sp, fontWeight = FontWeight.Medium),
                            )
                            val note = when {
                                snap?.needsLogin == true -> "  請重新登入"
                                snap?.error != null -> "  ⚠"
                                else -> snap?.plan?.let { "  $it" } ?: ""
                            }
                            Text(note, style = TextStyle(color = subColor, fontSize = 11.sp))
                        }
                        snap?.windows.orEmpty().forEach { w ->
                            Row(
                                modifier = GlanceModifier.fillMaxWidth().padding(top = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    w.label,
                                    style = TextStyle(color = subColor, fontSize = 11.sp),
                                    modifier = GlanceModifier.defaultWeight(),
                                    maxLines = 1,
                                )
                                Text(
                                    "${TimeFormat.resetShort(w.resetsAt)}  ${TimeFormat.percent(w.usedPercent)}",
                                    style = TextStyle(color = textColor, fontSize = 11.sp),
                                    maxLines = 1,
                                )
                            }
                            LinearProgressIndicator(
                                progress = (w.usedPercent / 100.0).toFloat().coerceIn(0.01f, 1f),
                                modifier = GlanceModifier.fillMaxWidth().height(4.dp),
                                color = ColorProvider(Color(provider.color)),
                                backgroundColor = ColorProvider(Color(0x33888888)),
                            )
                        }
                    }
                }
            }
        }
    }
}
