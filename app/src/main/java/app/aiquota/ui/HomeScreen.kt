package app.aiquota.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.aiquota.core.LoginRequest
import app.aiquota.core.Providers
import app.aiquota.core.QuotaProvider
import app.aiquota.core.QuotaGroup
import app.aiquota.core.QuotaSnapshot
import app.aiquota.core.QuotaStatus
import app.aiquota.core.QuotaWindow
import app.aiquota.core.Store
import app.aiquota.core.TimeFormat
import app.aiquota.core.grouped
import app.aiquota.core.isStale
import app.aiquota.core.plainLabel
import app.aiquota.core.statusOf
import app.aiquota.login.LoginActivity
import app.aiquota.notify.QuotaNotification
import app.aiquota.refresh.RefreshPolicy
import app.aiquota.refresh.Refresher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val store = remember { Store.get(context) }
    val scope = rememberCoroutineScope()
    val snapshots by store.snapshots.collectAsState()
    val signedIn by store.signedIn.collectAsState()
    val notifyOn by store.notificationEnabled.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var showUpdate by remember { mutableStateOf<Boolean?>(true) } // true = 啟動時靜默檢查
    var pasteFor by remember { mutableStateOf<Pair<QuotaProvider, LoginRequest>?>(null) }
    var confirmSignOut by remember { mutableStateOf<QuotaProvider?>(null) }

    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            try { Refresher.refreshAll(context) } finally { refreshing = false }
        }
    }

    // 每次回到這個畫面就更新，停在畫面上時也持續更新
    LifecycleResumeEffect(Unit) {
        val updating = scope.launch {
            // 沒網路時也要做：自動更新的服務只能趁 App 在畫面上時啟動
            Refresher.updateViews(context)
            Refresher.refreshDue(context, RefreshPolicy.ON_OPEN_MS)
            while (isActive) {
                delay(RefreshPolicy.TICK_MS)
                Refresher.refreshDue(context)
            }
        }
        // 「幾分鐘前」和「資料太舊」要跟著時間變
        val clock = scope.launch {
            while (isActive) {
                now = System.currentTimeMillis()
                delay(10_000)
            }
        }
        onPauseOrDispose {
            updating.cancel()
            clock.cancel()
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(context, "沒有通知權限，無法在通知欄顯示", Toast.LENGTH_LONG).show()
        scope.launch { Refresher.updateViews(context) }
    }
    fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !QuotaNotification.canPost(context)) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        if (notifyOn) askNotificationPermission()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AI 用量") },
                actions = {
                    IconButton(onClick = { refresh() }, enabled = !refreshing) {
                        Icon(Icons.Filled.Refresh, contentDescription = "重新整理")
                    }
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "更多")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("檢查更新") }, onClick = { menu = false; showUpdate = false })
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (refreshing) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            items(Providers.all, key = { it.id }) { p ->
                ProviderCard(
                    provider = p,
                    signedIn = p.id in signedIn,
                    snapshot = snapshots[p.id],
                    now = now,
                    onLogin = { context.startActivity(LoginActivity.intent(context, p.id)) },
                    onBrowserLogin = {
                        val req = p.newBrowserLogin()
                        store.savePendingLogin(p.id, req)
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(req.authorizeUrl)))
                        pasteFor = p to req
                    },
                    onSignOut = { confirmSignOut = p },
                )
            }
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                  Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("在通知欄常駐顯示", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "收合成一行，點一下就在通知列展開。開著時，手機螢幕亮著就會每幾分鐘自動更新；關掉的話，背景大約每 15 分鐘才更新一次。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = notifyOn,
                            onCheckedChange = {
                                store.setNotificationEnabled(it)
                                if (it) askNotificationPermission()
                                scope.launch { Refresher.updateViews(context) }
                            },
                        )
                    }
                  }
                }
            }
            item {
                Text(
                    "每個 AI 都有兩份額度：「這 5 小時」和「這週」。其中一份用完就要等它重設。\n" +
                        "沒用完的額度到了重設日期就會歸零重算，不會累積。寫「還沒起算」的，要開始用才會有重設時間。\n" +
                        "進度條有顏色的是已經用掉的，沒顏色的是還剩的。\n" +
                        "桌面小工具：長按桌面 →「小工具」→ 找「AI 用量」。\n" +
                        "登入資料只存在這支手機，App 只讀取用量，不會用你的帳號做其他事。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }

    pasteFor?.let { (p, req) ->
        PasteCodeDialog(
            provider = p,
            onDismiss = { pasteFor = null },
            onSubmit = { code ->
                scope.launch {
                    try {
                        val cred = p.finishBrowserLogin(code, store.pendingLogin(p.id) ?: req)
                        store.saveCredentials(p.id, cred)
                        store.clearPendingLogin(p.id)
                        pasteFor = null
                        refresh()
                    } catch (e: Exception) {
                        Toast.makeText(context, e.message ?: "登入失敗", Toast.LENGTH_LONG).show()
                    }
                }
            },
        )
    }

    confirmSignOut?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmSignOut = null },
            title = { Text("登出 ${p.name}？") },
            text = { Text("會刪除這支手機上存的 ${p.name} 登入資料。") },
            confirmButton = {
                TextButton(onClick = {
                    p.onSignOut()
                    store.signOut(p.id)
                    confirmSignOut = null
                    scope.launch { Refresher.updateViews(context) }
                }) { Text("登出") }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = null }) { Text("取消") } },
        )
    }

    showUpdate?.let { silent -> UpdateDialog(silent = silent, onDismiss = { showUpdate = null }) }
}

@Composable
private fun ProviderCard(
    provider: QuotaProvider,
    signedIn: Boolean,
    snapshot: QuotaSnapshot?,
    now: Long,
    onLogin: () -> Unit,
    onBrowserLogin: () -> Unit,
    onSignOut: () -> Unit,
) {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(provider.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                snapshot?.plan?.let {
                    Text(
                        "  ·  $it",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                // 沒有分組的 AI，能不能用直接標在名稱旁邊
                snapshot?.windows.orEmpty().grouped().singleOrNull { it.name == null }
                    ?.takeIf { signedIn && !snapshot!!.needsLogin }
                    ?.let { StatusPill(snapshot!!.statusOf(it, now)) }
                if (signedIn) TextButton(onClick = onSignOut) { Text("登出") }
            }
            if (!signedIn) {
                Text(
                    provider.loginHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onLogin) { Text("登入") }
                    if (provider.supportsBrowserLogin) {
                        OutlinedButton(onClick = onBrowserLogin) { Text("手動貼上授權碼") }
                    }
                }
                return@Column
            }
            snapshot?.account?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            snapshot?.error?.let {
                Spacer(Modifier.height(6.dp))
                Text("⚠ $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (snapshot.needsLogin) {
                    TextButton(onClick = onLogin) { Text("重新登入") }
                }
            }
            val windows = snapshot?.windows.orEmpty()
            if (windows.isEmpty() && snapshot?.error == null) {
                Spacer(Modifier.height(8.dp))
                Text("讀取中…", style = MaterialTheme.typography.bodyMedium)
            }
            windows.grouped().forEachIndexed { i, g ->
                if (g.name != null) {
                    if (i > 0) HorizontalDivider(Modifier.padding(top = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    GroupSection(g.name, g, snapshot!!.statusOf(g, now), Color(provider.color))
                } else {
                    GroupBody(g, Color(provider.color))
                }
            }
            snapshot?.updatedAt?.takeIf { it > 0 }?.let {
                Spacer(Modifier.height(8.dp))
                val stale = snapshot.isStale(now)
                Text(
                    "更新於 ${TimeFormat.clock(it)}（${TimeFormat.ago(it, now)}）" +
                        if (stale && !snapshot.needsLogin) "，請按右上角重新整理" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 一組模型：名稱、現在能不能用、哪些模型算這組，以及還剩多少 */
@Composable
private fun GroupSection(name: String, group: QuotaGroup, status: QuotaStatus, color: Color) {
    Column(Modifier.padding(top = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            StatusPill(status)
        }
        val hint = when (name) {
            "Gemini 模型" -> "名字有 Gemini 的模型都用這份額度"
            "Claude / GPT 模型" -> "名字有 Claude 或 GPT 的模型都用這份額度"
            else -> group.models
        }
        hint?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        GroupBody(group, color)
    }
}

/** 每份額度用了多少；有額度用完時，先說什麼時候恢復 */
@Composable
private fun GroupBody(group: QuotaGroup, color: Color) {
    val limit = group.tightest()
    if (group.status() == QuotaStatus.OUT && limit != null) UsedUpNote(limit)
    group.windows.forEach { WindowRow(it, color) }
}

@Composable
private fun UsedUpNote(limit: QuotaWindow) {
    Column(Modifier.padding(top = 10.dp)) {
        Text(
            "${limit.plainLabel}的額度用完了",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        limit.resetsAt?.let {
            Text(
                "${TimeFormat.moment(it)} 恢復（${TimeFormat.until(it)}）",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun StatusPill(status: QuotaStatus) {
    val dark = isSystemInDarkTheme()
    val (text, color) = when (status) {
        QuotaStatus.OK -> "可以用" to if (dark) Color(0xFF8BD99A) else Color(0xFF1B6E32)
        QuotaStatus.LOW -> "快用完" to if (dark) Color(0xFFF5C451) else Color(0xFF7A5200)
        QuotaStatus.OUT -> "不能用" to MaterialTheme.colorScheme.error
        QuotaStatus.STALE -> "資料太舊" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = color,
        modifier = Modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun WindowRow(w: QuotaWindow, color: Color) {
    Column(Modifier.padding(top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(w.plainLabel, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                "${TimeFormat.reset(w)}  已用 ${TimeFormat.percent(w.usedPercent)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { (w.usedPercent / 100.0).toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            color = color,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            strokeCap = StrokeCap.Round,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun PasteCodeDialog(provider: QuotaProvider, onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("貼上 ${provider.name} 授權碼") },
        text = {
            Column {
                Text(
                    "在瀏覽器登入並按「授權」後，頁面會顯示一段授權碼。按「複製」，回到這裡貼上。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = code, onValueChange = { code = it }, singleLine = true, label = { Text("授權碼") })
            }
        },
        confirmButton = { TextButton(onClick = { onSubmit(code) }, enabled = code.isNotBlank()) { Text("完成登入") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
