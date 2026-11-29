// ui/DesktopHostsScreen.kt — 底栏「服务」栏下的「桌面端」页
//
// 一台桌面端(Electrobun / Electron 桌面壳)给每个工作区起一个独立的 zai
// 进程、一个独立端口;开了「局域网共享」之后那些 zai 绑 0.0.0.0,同网段的
// 手机就能把它们当后端连进来。
//
// 这一页做三件事:
//   1. 登记桌面机(填桌面端设置页「局域网共享」里显示的地址);
//   2. 列出那台桌面机的工作区(桌面端那边给的清单,含「运行中」状态);
//   3. 选中工作区 → 请桌面端把它切过去 → 用原生 Agent 打开。
//
// 为什么第 3 步要走 activate 而不是直接换地址:桌面端给**没起过进程**的
// 工作区不分配端口,地址要等 activate 才拿得到;而且桌面端在端口冲突时会
// 重新分配端口 —— 一律以 activate 返回的 url 为准。
package io.github.hotmanxp.lanagent.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Folder
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.RefreshCw
import com.composables.icons.lucide.Trash2
import io.github.hotmanxp.lanagent.R
import io.github.hotmanxp.lanagent.data.DesktopWorkspaceEntry
import io.github.hotmanxp.lanagent.data.activateDesktopWorkspace
import io.github.hotmanxp.lanagent.data.desktopHostsFlow
import io.github.hotmanxp.lanagent.data.resolveDesktopWorkspaces
import io.github.hotmanxp.lanagent.data.saveDesktopHosts
import io.github.hotmanxp.lanagent.model.DesktopHost
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 桌面端清单的轮询间隔 —— 「运行中」绿点得是活的。 */
private const val DESKTOP_POLL_INTERVAL_MS = 10_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DesktopHostsScreen(
    onBack: () -> Unit,
    /** 打开某个工作区:baseUrl 是客户端可达的地址,instanceName 是显示名。 */
    onOpenWorkspace: (baseUrl: String, instanceName: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    val hosts by context.desktopHostsFlow().collectAsState(initial = null)
    val current = hosts ?: emptyList()

    var entries by remember { mutableStateOf<List<DesktopWorkspaceEntry>>(emptyList()) }
    var expandedHostId by remember { mutableStateOf<String?>(null) }
    var busyWorkspaceId by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<DesktopHost?>(null) }
    var deleteConfirm by remember { mutableStateOf<DesktopHost?>(null) }

    fun persist(next: List<DesktopHost>) {
        scope.launch { context.saveDesktopHosts(next) }
    }

    // 工作区清单轮询。解析本身带 15s TTL 缓存(见 DesktopWorkspaces.kt),
    // 这里每 10s 叫一次,实际网络请求约每 15s 一次。
    LaunchedEffect(current) {
        if (current.isEmpty()) {
            entries = emptyList()
            return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                entries = context.resolveDesktopWorkspaces()
                delay(DESKTOP_POLL_INTERVAL_MS)
            }
        }
    }

    /**
     * 打开一个工作区:先请桌面端切过去(它会保证进程起来,并给出客户端可达
     * 的地址),再用原生 Agent 打开。
     */
    fun openWorkspace(entry: DesktopWorkspaceEntry) {
        if (busyWorkspaceId != null) return
        busyWorkspaceId = entry.workspace.id
        scope.launch {
            try {
                val url = activateDesktopWorkspace(entry)
                val label = entry.workspace.customName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: entry.workspace.name.ifBlank { entry.workspace.cwd }
                onOpenWorkspace(url, label)
            } catch (t: Throwable) {
                snackbarHostState.showSnackbar(
                    context.getString(
                        R.string.desktop_open_failed,
                        t.message ?: t.toString(),
                    )
                )
            } finally {
                busyWorkspaceId = null
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.desktop_title)) },
                navigationIcon = { WbBackIcon(onBack) },
                actions = {
                    IconButton(onClick = {
                        scope.launch { entries = context.resolveDesktopWorkspaces(true) }
                    }) {
                        Icon(
                            imageVector = Lucide.RefreshCw,
                            contentDescription = stringResource(R.string.desktop_refresh_cd),
                        )
                    }
                    IconButton(onClick = { adding = true }) {
                        Icon(
                            imageVector = Lucide.Plus,
                            contentDescription = stringResource(R.string.desktop_add_cd),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        if (current.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(
                        painter = painterResource(R.drawable.wb_mascot),
                        contentDescription = null,
                        modifier = Modifier.width(120.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.desktop_empty_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items = current, key = { it.id }) { host ->
                    DesktopHostCard(
                        host = host,
                        entries = entries.filter { it.hostId == host.id },
                        expanded = expandedHostId == host.id,
                        busyWorkspaceId = busyWorkspaceId,
                        onToggle = {
                            expandedHostId = if (expandedHostId == host.id) null else host.id
                        },
                        onOpenWorkspace = ::openWorkspace,
                        onEdit = { editing = host },
                        onDelete = { deleteConfirm = host },
                    )
                }
            }
        }
    }

    if (adding) {
        EditDesktopHostDialog(
            initial = null,
            onDismiss = { adding = false },
            onConfirm = { newHost ->
                persist(current + newHost)
                adding = false
            },
        )
    }

    editing?.let { target ->
        EditDesktopHostDialog(
            initial = target,
            onDismiss = { editing = null },
            onConfirm = { updated ->
                persist(current.map { if (it.id == target.id) updated else it })
                editing = null
            },
        )
    }

    deleteConfirm?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteConfirm = null },
            title = { Text(stringResource(R.string.desktop_delete_title)) },
            text = { Text("${target.name} (${target.baseUrl})") },
            confirmButton = {
                TextButton(onClick = {
                    persist(current.filter { it.id != target.id })
                    if (expandedHostId == target.id) expandedHostId = null
                    deleteConfirm = null
                }) {
                    Text(
                        text = stringResource(R.string.svc_action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirm = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }
}

/**
 * 一台桌面端的卡片。展开后列出它的工作区。
 */
@Composable
private fun DesktopHostCard(
    host: DesktopHost,
    entries: List<DesktopWorkspaceEntry>,
    expanded: Boolean,
    busyWorkspaceId: String?,
    onToggle: () -> Unit,
    onOpenWorkspace: (DesktopWorkspaceEntry) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    // 离线判定:这台桌面机这一轮没有应答(entries 里每条都 offline)。
    val online = entries.any { it.online }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 4.dp, height = 34.dp)
                        .background(Color(host.accent), RoundedCornerShape(2.dp))
                )
                Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(
                        text = host.name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = host.baseUrl,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                DesktopOnlineBadge(if (entries.isEmpty()) null else online)
                Icon(
                    imageVector = if (expanded) Lucide.ChevronDown else Lucide.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }

            if (expanded) {
                if (entries.isEmpty()) {
                    Text(
                        text = stringResource(R.string.desktop_no_workspace),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                } else {
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        entries.forEach { entry ->
                            DesktopWorkspaceRow(
                                entry = entry,
                                busy = busyWorkspaceId == entry.workspace.id,
                                onOpen = { onOpenWorkspace(entry) },
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Lucide.Pencil,
                        contentDescription = stringResource(R.string.svc_action_edit),
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Lucide.Trash2,
                        contentDescription = stringResource(R.string.svc_action_delete),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/** 一行工作区:名字 + 目录 + 运行中绿点 + 「打开」。 */
@Composable
private fun DesktopWorkspaceRow(
    entry: DesktopWorkspaceEntry,
    busy: Boolean,
    onOpen: () -> Unit,
) {
    val workspace = entry.workspace
    val label = workspace.customName?.trim()?.takeIf { it.isNotEmpty() }
        ?: workspace.name.ifBlank { workspace.cwd }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Lucide.Folder,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (workspace.running) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(WbPalette.Green, RoundedCornerShape(3.dp))
                    )
                }
            }
            Text(
                text = workspace.cwd,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 1.8.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            TextButton(onClick = onOpen) {
                Text(stringResource(R.string.desktop_open_action))
            }
        }
    }
}

/**
 * 在线 / 离线 / 未知 三态徽标。
 *
 * 在线用品牌绿(与远程服务页同色);离线用灰而不是红 —— 桌面机没开局域网共享
 * 或者没在跑是常态,不是错误。
 */
@Composable
private fun DesktopOnlineBadge(online: Boolean?) {
    val (textRes, color) = when (online) {
        true -> R.string.desktop_state_online to WbPalette.Green
        false -> R.string.desktop_state_offline to MaterialTheme.colorScheme.onSurfaceVariant
        null -> R.string.desktop_state_unknown to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(color = color, shape = RoundedCornerShape(3.dp))
        )
        Spacer(Modifier.width(5.dp))
        Text(text = stringResource(textRes), fontSize = 11.sp, color = color)
    }
}
