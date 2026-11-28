package app.aiquota.login

import android.net.Uri
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import kotlin.concurrent.thread

/**
 * 只聽 127.0.0.1 的迷你 HTTP 伺服器，用來接住瀏覽器登入完成後轉回 http://localhost:PORT/callback 的那一次請求。
 * 手機外的裝置連不到。
 */
class LoopbackServer(
    port: Int,
    private val path: String,
    /** 收到 callback 時呼叫；回傳要顯示在瀏覽器上的 HTML */
    private val onCallback: (Uri) -> String,
) : Closeable {
    private val socket = ServerSocket(port, 4, InetAddress.getByName("127.0.0.1"))

    init {
        thread(name = "login-loopback", isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: SocketException) { break }
                client.use { c ->
                    c.soTimeout = 10_000
                    val line = c.getInputStream().bufferedReader().readLine().orEmpty() // GET /callback?... HTTP/1.1
                    val target = line.split(' ').getOrNull(1).orEmpty()
                    val uri = Uri.parse("http://localhost$target")
                    val html = if (uri.path == path) onCallback(uri) else ""
                    val status = if (uri.path == path) "200 OK" else "404 Not Found"
                    val body = html.toByteArray()
                    val head = "HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\n" +
                        "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    c.getOutputStream().apply { write(head.toByteArray()); write(body); flush() }
                }
            }
        }
    }

    override fun close() = runCatching { socket.close() }.let { }
}
