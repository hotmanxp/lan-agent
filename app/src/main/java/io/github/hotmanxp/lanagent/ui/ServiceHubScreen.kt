// ui/ServiceHubScreen.kt — 底栏「服务」栏的 hub 页
//
// 0.24.0 之前底栏把「实例」「SSH」各占一栏,「服务」栏只剩一条转码服务卡片,
// 五个格子里两个是同类东西(局域网运维入口),层级是平的、语义是散的。
// 现在收成四栏:「服务」变成一个 hub,内含三张卡片 —— 局域网实例管理 /
// 局域网 SSH 服务 / 转码服务,各自 push 到独立路由(`service/*`)。
//
// 卡片摘要都是**现成数据源的条数**,不额外发请求:实例走
// `resolveAgentInstances()`(永不抛异常,拿不到就是 0),SSH / 转码服务直接读
// DataStore 里的 JSON 列表长度。探活细节留给子页,hub 只回答「有没有、几个」。
package io.github.hotmanxp.lanagent.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Cpu
import com.composables.icons.lucide.FolderSync
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Monitor
import com.composables.icons.lucide.Network
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.Server
import com.composables.icons.lucide.SquareTerminal
import com.composables.icons.lucide.Terminal
import io.github.hotmanxp.lanagent.R
import io.github.hotmanxp.lanagent.data.AgentInstance
import io.github.hotmanxp.lanagent.data.DEFAULT_LAN_SHARE_URL
import io.github.hotmanxp.lanagent.data.desktopHostsFlow
import io.github.hotmanxp.lanagent.data.lanShareUrlFlow
import io.github.hotmanxp.lanagent.data.remoteServicesFlow
import io.github.hotmanxp.lanagent.data.resolveAgentInstances
import io.github.hotmanxp.lanagent.data.saveLanShareUrl
import io.github.hotmanxp.lanagent.data.sshHostsFlow
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServiceHubScreen(
    onOpenInstances: () -> Unit,
    onOpenSsh: () -> Unit,
    onOpenRemoteServices: () -> Unit,
    onOpenAaTerminal: () -> Unit,
    onOpenAaInstances: () -> Unit,
    onOpenDesktop: () -> Unit,
    /** 直接开全屏 WebView —— 「局域网共享」只有网页形态,没有子页。 */
    onOpenUrl: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 实例目录要走网络,不能同步算。首帧 null = 还在探,摘要位留空而不是闪 0。
    var instances by remember { mutableStateOf<List<AgentInstance>?>(null) }
    LaunchedEffect(Unit) {
        instances = context.resolveAgentInstances()
    }
    val hosts by context.sshHostsFlow().collectAsState(initial = emptyList())
    val services by context.remoteServicesFlow().collectAsState(initial = null)
    // 桌面端清单是本地 DataStore —— 没有网络往返,首帧就有。
    val desktopHosts by context.desktopHostsFlow().collectAsState(initial = emptyList())
    // 局域网共享地址同理是本地 DataStore。首帧给默认值,避免摘要位闪一下空。
    val lanShareUrl by context.lanShareUrlFlow().collectAsState(initial = DEFAULT_LAN_SHARE_URL)
    var editingLanShare by remember { mutableStateOf(false) }

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.tab_services)) }) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item("instances") {
                ServiceCard(
                    icon = Lucide.Server,
                    title = stringResource(R.string.service_instances_title),
                    subtitle = instances?.let { list ->
                        val online = list.count { it.online }
                        stringResource(R.string.service_instances_summary, list.size, online)
                    } ?: stringResource(R.string.service_loading),
                    onClick = onOpenInstances,
                )
            }
            item("ssh") {
                ServiceCard(
                    icon = Lucide.Terminal,
                    title = stringResource(R.string.service_ssh_title),
                    subtitle = stringResource(R.string.service_ssh_summary, hosts.size),
                    onClick = onOpenSsh,
                )
            }
            item("aa-terminal") {
                ServiceCard(
                    // 0.24.2:AA 远程终端与局域网 SSH 并排。两处终端共用同一个
                    // xterm.js 渲染器,只换数据源(见 AaTerminalScreen.kt 文件头)。
                    icon = Lucide.SquareTerminal,
                    title = stringResource(R.string.service_aa_terminal_title),
                    subtitle = stringResource(R.string.service_aa_terminal_summary),
                    onClick = onOpenAaTerminal,
                )
            }
            item("aa-instances") {
                ServiceCard(
                    // 走 AA Cloud 的 shell.exec 通道,管理远端 zai 的实例:
                    // start / stop / restart / remove。复用 AA 客户端已登录的
                    // Bearer token,不需要新账号体系。
                    icon = Lucide.Cpu,
                    title = stringResource(R.string.service_aa_instances_title),
                    subtitle = stringResource(R.string.service_aa_instances_summary),
                    onClick = onOpenAaInstances,
                )
            }
            item("remote") {
                ServiceCard(
                    icon = Lucide.Network,
                    title = stringResource(R.string.service_remote_title),
                    // null = DataStore 首帧还没回来,同样先不写死 0。
                    subtitle = services?.let {
                        stringResource(R.string.service_remote_summary, it.size)
                    } ?: stringResource(R.string.service_loading),
                    onClick = onOpenRemoteServices,
                )
            }
            item("lan-share") {
                ServiceCard(
                    // 本机跑的 lan-share(文件共享 + 终端),只有一个网页形态:
                    // 点整卡直接开 WebView,地址走卡片右侧的铅笔改。
                    icon = Lucide.FolderSync,
                    title = stringResource(R.string.service_lan_share_title),
                    subtitle = lanShareUrl.removePrefix("http://").removePrefix("https://").trimEnd('/'),
                    onClick = { onOpenUrl(lanShareUrl) },
                    onEdit = { editingLanShare = true },
                )
            }
            item("desktop") {
                ServiceCard(
                    // 桌面端(Electrobun / Electron 桌面壳)的工作区:每个工作区
                    // 一个 zai 进程,开了「局域网共享」后手机能按 IP 连进来。
                    icon = Lucide.Monitor,
                    title = stringResource(R.string.service_desktop_title),
                    subtitle = stringResource(R.string.service_desktop_summary, desktopHosts.size),
                    onClick = onOpenDesktop,
                )
            }
        }
    }

    if (editingLanShare) {
        EditLanShareUrlDialog(
            initial = lanShareUrl,
            onDismiss = { editingLanShare = false },
            onConfirm = { next ->
                scope.launch { context.saveLanShareUrl(next) }
                editingLanShare = false
            },
        )
    }
}

/**
 * 一张服务入口卡。视觉与 `SettingsScreen` 的 SettingsCard 同源(同 Surface +
 * 同圆角 + 同描边),但多一个左侧图标和右侧 chevron —— 那是「点进去」的可供性信号。
 */
@Composable
private fun ServiceCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    /**
     * 传了就多画一个铅笔 —— 卡片本身仍然是「点进去」,铅笔是它旁边独立的
     * 次级动作(目前只有「局域网共享」用:改地址)。不传就还是原来的样子。
     */
    onEdit: (() -> Unit)? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
            Column(
                modifier = Modifier.padding(start = 14.dp).weight(1f),
            ) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (onEdit != null) {
                // 不用 IconButton:它的 minimumInteractiveComponentSize(48dp)会把
                // 这张卡的行高撑到比隔壁几张高,一屏六张卡就不齐了。
                Box(
                    modifier = Modifier.size(32.dp).clickable(onClick = onEdit),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Lucide.Pencil,
                        contentDescription = stringResource(R.string.service_lan_share_edit_cd),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Icon(
                imageVector = Lucide.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
