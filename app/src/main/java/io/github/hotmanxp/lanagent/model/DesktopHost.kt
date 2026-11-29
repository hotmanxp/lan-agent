// model/DesktopHost.kt — 「桌面端」相关数据模型
//
// 桌面端(Electrobun / Electron 桌面壳)给每个工作区起一个独立的 zai 进程、
// 一个独立端口。开了「局域网共享」之后那些 zai 绑 0.0.0.0,同网段设备就能
// 按 `http://<桌面机IP>:<端口>` 把它们当后端连进来。
//
// 桌面壳自己已经把这个控制面暴露出来了(每个工作区的 zai 都带桥的环境变量):
//   GET  /api/desktop/workspaces            → 工作区清单
//   POST /api/desktop/workspaces/:id/activate → 切到某个工作区
// 手机端要做的只是**消费**它:登记桌面机 → 列它的工��区 → 切过去。
package io.github.hotmanxp.lanagent.model

import kotlinx.serialization.Serializable

/**
 * 一台登记在手机上的桌面端。
 *
 * [baseUrl] 是**入口**:桌面机上**某一个**正在跑的 zai 的地址
 * (形如 `http://192.168.101.61:9303`)。为什么只要一个而不是每个工作区
 * 各填一个:
 *   - `GET /api/desktop/workspaces` 在**每个**工作区的端口上都可用(每个
 *     zai 子进程都带桥的环境变量),所以一个入口就能拿到全部工作区及其端口;
 *   - 桌面端设置页「局域网共享」里显示的就是当前工作区的那个地址,照抄即可。
 *
 * 代价:入口指向的工作区进程要是没了(桌面端把它 LRU 回收了),这个入口就
 * 失联,得改地址。所以 [baseUrl] 可编辑。
 */
@Serializable
data class DesktopHost(
    val id: String,
    val name: String,
    /** 入口地址,`http://host:port` 形式。 */
    val baseUrl: String,
    /** ARGB Int(照 [RemoteService.accent] 的约定),UI 侧 `Color(accent)`。 */
    val accent: Int = 0xFF1677FF.toInt(),
)

/**
 * 桌面端上的一个工作区。
 *
 * [port] 是该工作区 zai 进程的端口 —— 与 [DesktopHost.baseUrl] 的主机名
 * 拼起来就是它自己的 baseUrl。
 *
 * [running] 表示那个 zai 进程**还活着**。为 false 时切过去要请桌面端先
 * 把它拉起来(activate 会做这件事)。
 */
@Serializable
data class DesktopWorkspace(
    val id: String,
    val name: String,
    /** 用户起的别名;缺省表示没改过名。 */
    val customName: String? = null,
    val cwd: String = "",
    val port: Int = 0,
    /** 老壳不返回这个字段,缺省按「没在跑」处理。 */
    val running: Boolean = false,
)

/**
 * 工作区清单(对应桌面端 `GET /api/desktop/workspaces` 的响应)。
 *
 * 响应里还有一个 `running: [{id, port, pid}]`(壳那边活着的进程),这里不用
 * —— 每个工作区自带 `running` 字段,够画绿点了。
 */
@Serializable
data class DesktopWorkspaceList(
    val workspaces: List<DesktopWorkspace> = emptyList(),
    /** 壳那边的当前工作区。**对远程客户端没有意义**(那是桌面机自己在看的)。 */
    val currentId: String? = null,
)

/**
 * 切工作区的结果(对应桌面端 `POST /api/desktop/workspaces/:id/activate`)。
 *
 * [url] 是**客户端自己可达**的地址(桌面端用请求 Host 头里的主机名 + 目标
 * 工作区端口拼的)。这是原生 Agent 路径下唯一有用的字段 —— 「谁来导航」
 * 那件事在原生路径里不存在(没有窗口可导航)。
 */
@Serializable
data class DesktopActivation(
    val url: String = "",
    /** 目标工作区的进程是不是这次现起的。 */
    val started: Boolean = false,
    /**
     * 壳有没有驱动**它自己的窗口**导航。
     *
     * 局域网客户端拿到的永远是 `false`(客户端要自己跳)。老壳不返回这个
     * 字段 —— 缺省按 `false` 处理:宁可让客户端自己跳,也不能静默不动。
     */
    val navigated: Boolean = false,
)
