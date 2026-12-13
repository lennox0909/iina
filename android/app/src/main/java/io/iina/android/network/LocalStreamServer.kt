package io.iina.android.network

import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Lightweight 127.0.0.1 HTTP/1.1 range-streaming proxy for libmpv.
 * Bridges SMB2/SMB3 (via SMBJ) and WebDAV HTTP/HTTPS (via OkHttp) with full byte-range seeking.
 */
object LocalStreamServer {

    private const val TAG = "IINA-StreamProxy"
    private const val CHUNK_SIZE = 256 * 1024

    data class StreamTarget(
        val server: NetworkServer,
        val remotePath: String,
        val fileName: String
    )

    private val targets = ConcurrentHashMap<String, StreamTarget>()
    private val workerPool = Executors.newCachedThreadPool()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var port: Int = 0

    @Synchronized
    private fun ensureStarted(): Int {
        if (serverSocket != null && !serverSocket!!.isClosed) {
            return port
        }
        val socket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        port = socket.localPort
        Log.i(TAG, "Started local stream proxy on 127.0.0.1:$port")

        Thread({
            while (!socket.isClosed) {
                try {
                    val client = socket.accept()
                    workerPool.execute { handleClient(client) }
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }, "IINA-StreamAccept").apply { isDaemon = true }.start()

        return port
    }

    fun registerStream(server: NetworkServer, remotePath: String, fileName: String): String {
        val listenPort = ensureStarted()
        val token = UUID.randomUUID().toString()
        if (targets.size > 64) {
            targets.clear()
        }
        targets[token] = StreamTarget(server, remotePath, fileName)
        val safeName = java.net.URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
        return "http://127.0.0.1:$listenPort/stream/$token/$safeName"
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 30_000
                val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawPath = parts[1].substringBefore('?')

                var rangeHeader: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        val key = line.substring(0, idx).trim().lowercase()
                        val value = line.substring(idx + 1).trim()
                        if (key == "range") rangeHeader = value
                    }
                }

                val token = rawPath.removePrefix("/stream/").substringBefore('/')
                val target = targets[token]
                val out = client.getOutputStream()

                if (target == null) {
                    writeSimpleError(out, 404, "Not Found")
                    return
                }

                val headOnly = method == "HEAD"
                when (target.server.protocol) {
                    NetworkProtocol.SMB -> serveSmb(out, target, rangeHeader, headOnly)
                    NetworkProtocol.WEBDAV -> serveWebDav(out, target, rangeHeader, headOnly)
                }
            } catch (e: Exception) {
                // Broken pipe / connection reset is normal during libmpv seeking
                Log.d(TAG, "Stream connection closed: ${e.message}")
            }
        }
    }

    private fun serveSmb(
        out: OutputStream,
        target: StreamTarget,
        rangeHeader: String?,
        headOnly: Boolean
    ) {
        SmbClientHelper.openForStreaming(target.server, target.remotePath).use { openFile ->
            val fileSize = openFile.sizeBytes
            val range = parseRange(rangeHeader, fileSize)
            if (range == null) {
                writeSimpleError(out, 416, "Range Not Satisfiable")
                return
            }

            val (start, end, isPartial) = range
            val contentLength = (end - start + 1).coerceAtLeast(0L)
            val statusLine = if (isPartial) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"

            val headers = buildString {
                append("$statusLine\r\n")
                append("Content-Type: application/octet-stream\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: $contentLength\r\n")
                if (isPartial) {
                    append("Content-Range: bytes $start-$end/$fileSize\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            out.write(headers.toByteArray(Charsets.US_ASCII))
            out.flush()

            if (headOnly || contentLength == 0L) return

            val buffer = ByteArray(CHUNK_SIZE)
            var offset = start
            var remaining = contentLength
            while (remaining > 0) {
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val read = openFile.file.read(buffer, offset, 0, toRead)
                if (read <= 0) break
                out.write(buffer, 0, read)
                offset += read
                remaining -= read
            }
            out.flush()
        }
    }

    private fun serveWebDav(
        out: OutputStream,
        target: StreamTarget,
        rangeHeader: String?,
        headOnly: Boolean
    ) {
        WebDavClientHelper.executeRangeRequest(
            server = target.server,
            remotePath = target.remotePath,
            rangeHeader = rangeHeader,
            headOnly = headOnly
        ).use { resp ->
            val code = resp.code
            if (code !in 200..299 && code != 206) {
                writeSimpleError(out, code, resp.message.ifBlank { "Upstream Error" })
                return
            }
            val statusText = if (code == 206) "Partial Content" else "OK"
            val contentType = resp.header("Content-Type") ?: "application/octet-stream"
            val contentLength = resp.header("Content-Length")
            val contentRange = resp.header("Content-Range")

            val headers = buildString {
                append("HTTP/1.1 $code $statusText\r\n")
                append("Content-Type: $contentType\r\n")
                append("Accept-Ranges: bytes\r\n")
                if (!contentLength.isNullOrBlank()) {
                    append("Content-Length: $contentLength\r\n")
                }
                if (!contentRange.isNullOrBlank()) {
                    append("Content-Range: $contentRange\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            out.write(headers.toByteArray(Charsets.US_ASCII))
            out.flush()

            if (headOnly) return
            val bodyStream = resp.body?.byteStream() ?: return
            val buffer = ByteArray(CHUNK_SIZE)
            while (true) {
                val read = bodyStream.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
            }
            out.flush()
        }
    }

    private data class ByteRange(val start: Long, val end: Long, val isPartial: Boolean)

    private fun parseRange(rangeHeader: String?, totalSize: Long): ByteRange? {
        if (totalSize <= 0L) return ByteRange(0L, -1L, false)
        if (rangeHeader.isNullOrBlank() || !rangeHeader.startsWith("bytes=")) {
            return ByteRange(0L, totalSize - 1, false)
        }
        val spec = rangeHeader.removePrefix("bytes=").substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startStr = spec.substring(0, dash).trim()
        val endStr = spec.substring(dash + 1).trim()

        val start: Long
        val end: Long
        if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull() ?: return null
            start = (totalSize - suffix).coerceAtLeast(0L)
            end = totalSize - 1
        } else {
            start = startStr.toLongOrNull() ?: return null
            end = if (endStr.isEmpty()) {
                totalSize - 1
            } else {
                (endStr.toLongOrNull() ?: return null).coerceAtMost(totalSize - 1)
            }
        }
        if (start < 0 || start >= totalSize || end < start) return null
        return ByteRange(start, end, true)
    }

    private fun writeSimpleError(out: OutputStream, code: Int, message: String) {
        val resp = "HTTP/1.1 $code $message\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        out.write(resp.toByteArray(Charsets.US_ASCII))
        out.flush()
    }
}
