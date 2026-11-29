// data/DesktopApiWireTest.kt — 桌面端控制面的 wire 契约测试
//
// 桌面端那两个端点的形状(opencc-web `packages/zai/src/server/routes/desktop.ts`)
// 是跨仓库的约定:桌面壳改了返回字段,手机端就会静默拿到空清单。这里起一个
// 本地 HTTP 服务,把请求方法/路径与响应体都钉住。
//
// 为什么不用 com.sun.net.httpserver:Android 的编译 classpath 里没有它
// (android.jar 不含 JDK 的 jdk.httpserver 模块)。用裸 ServerSocket 手搓一个
// 最小 HTTP/1.1 应答器 —— okhttp 只要求「状态行 + 头 + body」齐全。
package io.github.hotmanxp.lanagent.data

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

class DesktopApiWireTest {

    private lateinit var server: ServerSocket
    private var baseUrl: String = ""

    /** 收到的请求:方法 + 路径。 */
    private val requests = mutableListOf<String>()

    /** 下一个响应。 */
    @Volatile
    private var status: Int = 200
    @Volatile
    private var body: String = "{}"

    @Before
    fun setUp() {
        server = ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"))
        val pool = Executors.newSingleThreadExecutor()
        pool.execute {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                try {
                    handle(socket)
                } catch (_: Exception) {
                    // 连接被客户端掐了 —— 忽略,继续接下一个。
                } finally {
                    runCatching { socket.close() }
                }
            }
        }
        baseUrl = "http://127.0.0.1:${server.localPort}"
    }

    @After
    fun tearDown() {
        runCatching { server.close() }
    }

    /** 读一次请求,回一次应答。 */
    private fun handle(socket: Socket) {
        val input = socket.getInputStream()
        val buffer = ByteArray(8192)
        var size = 0
        var headerEnd = -1
        while (headerEnd == -1) {
            val read = input.read(buffer, size, buffer.size - size)
            if (read <= 0) return
            size += read
            headerEnd = indexOfHeaderEnd(buffer, size)
        }
        val head = String(buffer, 0, headerEnd, Charsets.ISO_8859_1)
        val requestLine = head.substringBefore("\r\n")
        val parts = requestLine.split(' ')
        if (parts.size >= 2) requests.add("${parts[0]} ${parts[1]}")

        val contentLength = head.lineSequence()
            .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
            ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
        if (contentLength > 0) {
            // 请求体可能跟头一起到了(同一个 TCP 段)—— 已经读进 buffer 的那部分
            // 别再等,否则会一直等一个永远不会来的字节。
            val bodyStart = headerEnd + 4
            var remaining = contentLength - (size - bodyStart)
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(remaining, buffer.size))
                if (read <= 0) break
                remaining -= read
            }
        }

        val payload = body.toByteArray()
        val out = BufferedOutputStream(socket.getOutputStream())
        out.write(
            (
                "HTTP/1.1 $status ${reason(status)}\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${payload.size}\r\n" +
                    "Connection: close\r\n" +
                    "\r\n"
                ).toByteArray(Charsets.ISO_8859_1)
        )
        out.write(payload)
        out.flush()
    }

    private fun indexOfHeaderEnd(buffer: ByteArray, size: Int): Int {
        for (i in 0..size - 4) {
            if (buffer[i] == '\r'.code.toByte() && buffer[i + 1] == '\n'.code.toByte() &&
                buffer[i + 2] == '\r'.code.toByte() && buffer[i + 3] == '\n'.code.toByte()
            ) {
                return i
            }
        }
        return -1
    }

    private fun reason(code: Int): String = when (code) {
        200 -> "OK"
        404 -> "Not Found"
        502 -> "Bad Gateway"
        else -> "Status"
    }

    @Test
    fun `列工作区打到 GET api desktop workspaces 并解析出清单`() = runBlocking {
        body = """
            {"workspaces":[
              {"id":"ws_1","name":"code","cwd":"/Users/ethan/code","port":9305,"running":true},
              {"id":"ws_2","name":"lan-agent","cwd":"/Users/ethan/code/lan-agent","port":0,"running":false,
               "customName":"手机端"}
            ],"currentId":"ws_1","running":[]}
        """.trimIndent()
        val list = DesktopApi(baseUrl).listWorkspaces()
        assertEquals(listOf("GET /api/desktop/workspaces"), requests)
        assertEquals(2, list.workspaces.size)
        val first = list.workspaces[0]
        assertEquals("ws_1", first.id)
        assertEquals("/Users/ethan/code", first.cwd)
        assertEquals(9305, first.port)
        assertTrue(first.running)
        val second = list.workspaces[1]
        assertFalse(second.running)
        assertEquals("手机端", second.customName)
    }

    @Test
    fun `老壳不返回 running 字段时按没在跑处理`() = runBlocking {
        body = """{"workspaces":[{"id":"ws_1","name":"code","cwd":"/a","port":9305}]}"""
        val list = DesktopApi(baseUrl).listWorkspaces()
        assertFalse(list.workspaces[0].running)
    }

    @Test
    fun `激活打到 POST 并解析出客户端可达的地址`() = runBlocking {
        body = """{"url":"http://192.168.101.61:9306","started":true,"navigated":false}"""
        val activation = DesktopApi(baseUrl).activateWorkspace("ws_2")
        assertEquals(listOf("POST /api/desktop/workspaces/ws_2/activate"), requests)
        assertEquals("http://192.168.101.61:9306", activation.url)
        assertTrue(activation.started)
        assertFalse(activation.navigated)
    }

    @Test
    fun `服务端报错时抛 HttpException 并带出错误原文`() = runBlocking {
        status = 502
        body = """{"error":"bridge unreachable"}"""
        val error = runCatching { DesktopApi(baseUrl).listWorkspaces() }.exceptionOrNull()
        assertTrue(error is HttpException)
        assertTrue(error!!.message!!.contains("bridge unreachable"))
    }

    @Test
    fun `探活拿到任何响应就算在线`() = runBlocking {
        status = 404
        body = """{"error":"not found"}"""
        assertTrue(DesktopApi(baseUrl).probe())
    }

    @Test
    fun `连不上时探活返回 false`() = runBlocking {
        val dead = DesktopApi("http://127.0.0.1:1")
        assertFalse(dead.probe())
    }
}
