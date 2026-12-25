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
import androidx.glance.action.actionStartActivity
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
import app.aiquota.core.QuotaGroup
import app.aiquota.core.QuotaSnapshot
import app.aiquota.core.QuotaStatus
import app.aiquota.core.QuotaWindow
import app.aiquota.core.Store
import app.aiquota.core.TimeFormat
import app.aiquota.core.grouped
import app.aiquota.core.plainLabel
import app.aiquota.core.remainingPercent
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
                "AI 用量",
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
                        // 沒有分組的 AI：額度直接列在名稱下面
                        snap?.windows.orEmpty().filter { it.group == null }.forEach { WindowRow(it, provider) }
                    }
                }
                // Glance 一個 Column 最多 10 個子元件，所以每組模型自成一個 item
                snap?.windows.orEmpty().grouped().filter { it.name != null }.forEach { g ->
                    item { GroupBlock(g, provider) }
                }
            }
        }
    }
}

/** 一組模型：名稱、還能不能用，以及每條額度 */
@Composable
private fun GroupBlock(group: QuotaGroup, provider: QuotaProvider) {
    val color = GlanceTheme.colors.onSurface
    val status = group.status()
    Column(modifier = GlanceModifier.fillMaxWidth().padding(top = 5.dp)) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                group.name.orEmpty(),
                style = TextStyle(color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                modifier = GlanceModifier.defaultWeight(),
                maxLines = 1,
            )
            Text(
                when (status) {
                    QuotaStatus.OK -> "可以用"
                    QuotaStatus.LOW -> "快用完"
                    QuotaStatus.OUT -> "不能用"
                },
                style = TextStyle(
                    color = if (status == QuotaStatus.OUT) GlanceTheme.colors.error else color,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 1,
            )
        }
        val limit = group.tightest()
        if (status == QuotaStatus.OUT && limit != null) {
            // 用完了先說什麼時候恢復，其他額度用一行帶過
            Text(
                "${limit.plainLabel}的額度用完了" + (limit.resetsAt?.let { "，${TimeFormat.moment(it)} 恢復" } ?: ""),
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
                modifier = GlanceModifier.padding(top = 3.dp),
            )
            val others = group.windows.filter { it != limit }
            if (others.isNotEmpty()) {
                Text(
                    others.joinToString("、") { "${it.plainLabel}還剩 ${it.remainingPercent}%" } + "，要等恢復才能用",
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
                    modifier = GlanceModifier.padding(top = 2.dp),
                )
            }
        } else {
            group.windows.forEach { WindowRow(it, provider) }
        }
    }
}

@Composable
private fun WindowRow(w: QuotaWindow, provider: QuotaProvider) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().padding(top = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            w.plainLabel,
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
            modifier = GlanceModifier.defaultWeight(),
            maxLines = 1,
        )
        Text(
            "${TimeFormat.resetShort(w.resetsAt).let { if (it.isEmpty()) "" else "$it 補滿  " }}剩 ${w.remainingPercent}%",
            style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 11.sp),
            maxLines = 1,
        )
    }
    LinearProgressIndicator(
        progress = w.remainingPercent / 100f,
        modifier = GlanceModifier.fillMaxWidth().height(4.dp),
        color = ColorProvider(Color(provider.color)),
        backgroundColor = ColorProvider(Color(0x33888888)),
    )
}
