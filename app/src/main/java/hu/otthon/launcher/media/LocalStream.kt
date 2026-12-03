package hu.otthon.launcher.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.C as M3
import androidx.media3.datasource.DataSpec
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import hu.otthon.launcher.core.Streaming

/**
 * The library's files offered to the VLC engine over HTTP on the TV itself (127.0.0.1 only, each
 * file under a random name that is good for this run of the player). Read through
 * [LibraryDataSource], the same as Media3 reads them: one kept NAS connection, read-ahead, a
 * dropped read tried again. So VLC needs no NAS password and no SMB of its own, and a USB drive
 * goes the same way. Ranges are answered (VLC seeks by asking from another byte).
 */
class LocalStream(private val ctx: Context) : java.io.Closeable {
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val files = ConcurrentHashMap<String, Uri>()
    @Volatile private var open = true

    init {
        Thread({ accept() }, "stream").apply { isDaemon = true; start() }
    }

    /** The address VLC is given for a library file (otthon:// or file://). */
    fun url(file: Uri, name: String): String {
        val token = java.util.UUID.randomUUID().toString().replace("-", "")
        files[token] = file
        val ext = name.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() }
        return "http://127.0.0.1:${server.localPort}/$token" + (if (ext.isNotEmpty()) ".$ext" else "")
    }

    private fun accept() {
        while (open) {
            val s = try { server.accept() } catch (e: Exception) { if (open) PlayerLog.w(ctx, "stream: $e"); return }
            Thread({ serve(s) }, "stream-conn").apply { isDaemon = true; start() }
        }
    }

    private fun serve(s: Socket) {
        val src = LibraryDataSource(ctx)
        try {
            s.soTimeout = 60_000
            s.tcpNoDelay = true
            val input = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
            val request = input.readLine() ?: return
            val parts = request.split(' ')
            val method = parts.getOrNull(0) ?: return
            val token = parts.getOrNull(1)?.trimStart('/')?.substringBefore('.') ?: return
            var range: String? = null
            while (true) {
                val line = input.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
            }
            val out = s.getOutputStream()
            val uri = files[token]
            if (uri == null || (method != "GET" && method != "HEAD")) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
            // the size first (open from 0, nothing read yet)
            val size = src.open(DataSpec(uri))
            src.close()
            val (from, to) = Streaming.range(range, size)
            if ((from >= size && size > 0) || to < from || size <= 0) {
                out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$size\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
            val length = to - from + 1
            val head = StringBuilder()
            head.append(if (range != null) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            head.append("Content-Type: application/octet-stream\r\nAccept-Ranges: bytes\r\n")
            head.append("Content-Length: $length\r\n")
            if (range != null) head.append("Content-Range: bytes $from-$to/$size\r\n")
            head.append("Connection: close\r\n\r\n")
            out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            if (method == "HEAD" || length <= 0) { out.flush(); return }
            src.open(DataSpec.Builder().setUri(uri).setPosition(from).setLength(length).build())
            val buf = ByteArray(256 * 1024)
            var left = length
            while (left > 0 && open) {
                val n = src.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n == M3.RESULT_END_OF_INPUT || n < 0) break
                out.write(buf, 0, n)
                left -= n
            }
            out.flush()
        } catch (e: java.net.SocketException) {
            // VLC let go of the connection (a seek, the end): nothing wrong
        } catch (e: Exception) {
            PlayerLog.w(ctx, "stream: $e")
        } finally {
            try { src.close() } catch (e: Exception) { }
            try { s.close() } catch (e: Exception) { }
        }
    }

    override fun close() {
        open = false
        try { server.close() } catch (e: Exception) { }
        files.clear()
    }
}
