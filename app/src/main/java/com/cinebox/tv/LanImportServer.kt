package com.cinebox.tv

import android.os.Handler
import android.os.Looper
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * 局域网配置页：电视起一个极小的 HTTP 服务并展示二维码，
 * 手机扫码打开网页、在手机键盘上粘贴清单地址，提交后电视立即收到。
 *
 * 只在「手机扫码添加」弹窗打开时运行，关闭即停。
 */
class LanImportServer(private val onUrl: (String) -> Unit) {

    private var server: ServerSocket? = null
    private var thread: Thread? = null
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false

    var port: Int = 0
        private set

    fun start(): Boolean {
        stop()
        for (p in PORTS) {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(p))
                server = ss
                port = p
                break
            } catch (ignore: Throwable) {
            }
        }
        val ss = server ?: return false
        running = true
        thread = Thread {
            while (running) {
                try {
                    val client = ss.accept()
                    Thread { handle(client) }.start()
                } catch (e: Throwable) {
                    if (!running) break
                }
            }
        }.also { it.isDaemon = true; it.start() }
        return true
    }

    fun stop() {
        running = false
        try {
            server?.close()
        } catch (ignore: Throwable) {
        }
        server = null
        thread = null
    }

    private fun handle(client: Socket) {
        try {
            client.soTimeout = 8000
            val input = BufferedInputStream(client.getInputStream())
            val header = readHeader(input) ?: return
            val firstLine = header.lineSequence().firstOrNull().orEmpty()
            val parts = firstLine.split(' ')
            if (parts.size < 2) return
            val path = parts[1]

            when {
                path.startsWith("/add") -> {
                    val url = queryParam(path, "u")
                    if (url.isNullOrBlank() || !url.startsWith("http")) {
                        respond(client, "text/html; charset=utf-8", pageError())
                    } else {
                        main.post { onUrl(url) }
                        respond(client, "text/html; charset=utf-8", pageDone(url))
                    }
                }
                else -> respond(client, "text/html; charset=utf-8", pageForm())
            }
        } catch (ignore: Throwable) {
        } finally {
            try {
                client.close()
            } catch (ignore: Throwable) {
            }
        }
    }

    private fun readHeader(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        var prev = 0
        while (true) {
            val b = input.read()
            if (b == -1) break
            sb.append(b.toChar())
            if (sb.length > 8192) break
            if (prev == '\n'.code && b == '\n'.code) break
            if (prev == '\r'.code && b == '\n'.code && sb.endsWith("\r\n\r\n")) break
            prev = b
        }
        return sb.toString().ifBlank { null }
    }

    private fun queryParam(path: String, key: String): String? {
        val q = path.substringAfter('?', "")
        if (q.isEmpty()) return null
        for (pair in q.split('&')) {
            val k = pair.substringBefore('=')
            if (k == key) {
                return try {
                    URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
                } catch (e: Throwable) {
                    pair.substringAfter('=', "")
                }
            }
        }
        return null
    }

    private fun respond(client: Socket, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: $contentType\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\n" +
                "Connection: close\r\n\r\n"
        val out: OutputStream = client.getOutputStream()
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun pageForm(): String = html(
        """
        <h1>影匣TV · 添加订阅源</h1>
        <p class="tip">在手机上粘贴直播清单地址，提交后电视会自动添加并开始下载。</p>
        <form action="/add" method="get">
          <input type="text" name="u" placeholder="https:// 开头的 m3u 地址" autofocus>
          <button type="submit">发送到电视</button>
        </form>
        <p class="tip2">常用地址，点一下自动填入：</p>
        ${quick(PREFERRED)}
        """.trimIndent()
    )

    private fun pageDone(url: String): String = html(
        """
        <h1>已发送到电视</h1>
        <p class="tip">电视上会自动添加并下载这份清单，稍等几秒即可。</p>
        <div class="box">${escape(url)}</div>
        <p class="tip2">可以关掉这个页面了。</p>
        """.trimIndent()
    )

    private fun pageError(): String = html(
        """
        <h1>地址不对</h1>
        <p class="tip">只支持 http:// 或 https:// 开头的 m3u 地址。</p>
        <p><a class="back" href="/">返回重填</a></p>
        """.trimIndent()
    )

    private fun quick(list: List<Pair<String, String>>): String = list.joinToString(" ") { (name, url) ->
        "<button class=\"q\" type=\"button\" onclick=\"document.querySelector('input[name=u]').value='${escape(url)}'\">${escape(name)}</button>"
    }

    private fun escape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private fun html(body: String): String = """
        <!doctype html><html lang="zh-CN"><head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>影匣TV 添加订阅源</title>
        <style>
          body{margin:0;padding:24px 18px 48px;background:#0f1115;color:#e8ecf3;
               font-family:-apple-system,"PingFang SC","Microsoft YaHei",sans-serif}
          h1{font-size:20px;margin:0 0 6px}
          .tip{color:#8f9bab;font-size:14px;line-height:1.6;margin:0 0 18px}
          .tip2{color:#8f9bab;font-size:13px;margin:22px 0 10px}
          input{width:100%;box-sizing:border-box;padding:14px;border-radius:12px;
                border:1px solid #2a3240;background:#171b23;color:#e8ecf3;font-size:15px}
          button{width:100%;margin-top:14px;padding:15px;border:0;border-radius:12px;
                 background:linear-gradient(90deg,#2BB3E8,#5BE0C0);color:#06202b;
                 font-size:16px;font-weight:600}
          button.q{margin-top:10px;background:#1b2230;color:#cfe6ff;
                   font-size:13px;font-weight:400;text-align:left;padding:12px}
          .box{margin-top:16px;padding:12px;border-radius:10px;background:#171b23;
               color:#9fd8ef;font-size:13px;word-break:break-all}
          .back{color:#5BE0C0;text-decoration:none}
        </style></head><body>$body</body></html>
    """.trimIndent()

    companion object {
        private val PORTS = intArrayOf(8099, 8100, 8101, 8102)

        val PREFERRED = listOf(
            "影匣 全量清单（推荐）" to
                    "https://gh-proxy.com/https://raw.githubusercontent.com/osh168168168/cinebox/main/docs/lists/cn-hn.m3u",
            "影匣 全量清单（备用）" to
                    "https://raw.githubusercontent.com/osh168168168/cinebox/main/docs/lists/cn-hn.m3u",
            "海南移动 IPTV 源" to
                    "https://gh-proxy.com/https://raw.githubusercontent.com/osh168168168/cinebox/main/docs/lists/hn-mobile.m3u"
        )

        /** 取本机局域网 IPv4 地址，优先 192.168 / 10. 段 */
        fun localIp(): String? {
            val candidates = ArrayList<String>()
            try {
                for (ni in NetworkInterface.getNetworkInterfaces()) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (addr in ni.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val ip = addr.hostAddress ?: continue
                            if (!ip.startsWith("169.254.")) candidates.add(ip)
                        }
                    }
                }
            } catch (ignore: Throwable) {
            }
            return candidates.firstOrNull { it.startsWith("192.168.") }
                ?: candidates.firstOrNull { it.startsWith("10.") }
                ?: candidates.firstOrNull { it.startsWith("172.") }
                ?: candidates.firstOrNull()
        }
    }
}
