package dev.zapette.desktop.player

import dev.zapette.data.Http
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

object StreamProxy {
    private val client: OkHttpClient by lazy {
        Http.client.newBuilder()
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private val targets = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > MAX_TARGETS
    }
    private val ids = AtomicLong()
    private val active = AtomicReference<Call?>()

    private val server: ServerSocket by lazy {
        ServerSocket(0, 16, InetAddress.getLoopbackAddress()).also { socket ->
            thread(name = "stream-proxy", isDaemon = true) {
                while (!socket.isClosed) {
                    val connection = runCatching { socket.accept() }.getOrNull() ?: continue
                    thread(name = "stream-proxy-connection", isDaemon = true) { serve(connection) }
                }
            }
        }
    }

    fun url(target: String): String {
        val id = ids.incrementAndGet().toString()
        synchronized(targets) { targets[id] = target }
        val name = target.toHttpUrlOrNull()?.pathSegments?.lastOrNull()?.takeIf { it.isNotEmpty() } ?: "stream"
        return "http://127.0.0.1:${server.localPort}/$id/$name"
    }

    private fun serve(socket: Socket) = socket.use {
        runCatching {
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            val requestLine = readLine(input) ?: return@runCatching
            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: return@runCatching
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
            val (method, path) = requestLine.split(' ').let { it.getOrNull(0) to it.getOrNull(1) }
            val id = path?.trimStart('/')?.substringBefore('/')
            val target = id?.let { synchronized(targets) { targets[it] } }
            if (target == null || (method != "GET" && method != "HEAD")) {
                writeEmpty(output, 404, "Not Found")
                return@runCatching
            }
            val (call, response) = open(target, headers["range"], socket)
            if (response == null) {
                writeEmpty(output, 502, "Bad Gateway")
                return@runCatching
            }
            try {
                response.use { forward(it, method == "HEAD", output) }
            } finally {
                active.compareAndSet(call, null)
            }
        }
    }

    private fun open(target: String, range: String?, socket: Socket): Pair<Call?, Response?> {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RETRY_WINDOW_MS)
        var attempt = 0
        var lastCall: Call? = null
        while (true) {
            val request = Request.Builder()
                .url(target)
                .header("Accept-Encoding", "identity")
                .apply { if (range != null) header("Range", range) }
                .build()
            val call = client.newCall(request)
            lastCall = call
            active.getAndSet(call)?.cancel()
            val response = try {
                call.execute()
            } catch (e: IOException) {
                null
            }
            if (response != null && response.code !in RETRY_CODES) return call to response
            response?.close()
            active.compareAndSet(call, null)
            attempt++
            val wait = (RETRY_BASE_MS * attempt).coerceAtMost(RETRY_MAX_MS)
            if (call.isCanceled() || socket.isClosed || System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(wait) > deadline) {
                return lastCall to null
            }
            Thread.sleep(wait)
        }
    }

    private fun forward(response: Response, headOnly: Boolean, output: OutputStream) {
        val body = response.body
        val head = buildString {
            append("HTTP/1.1 ").append(response.code).append(' ').append(response.message.ifEmpty { "OK" }).append("\r\n")
            response.header("Content-Type")?.let { append("Content-Type: ").append(it).append("\r\n") }
            body?.contentLength()?.takeIf { it >= 0 }?.let { append("Content-Length: ").append(it).append("\r\n") }
            response.header("Content-Range")?.let { append("Content-Range: ").append(it).append("\r\n") }
            append("Accept-Ranges: bytes\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(head.toByteArray(Charsets.ISO_8859_1))
        output.flush()
        if (headOnly || body == null) return
        val source = body.byteStream()
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = source.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        output.flush()
    }

    private fun writeEmpty(output: OutputStream, code: Int, message: String) {
        output.write("HTTP/1.1 $code $message\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        output.flush()
    }

    private fun readLine(input: InputStream): String? {
        val bytes = java.io.ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (bytes.size() == 0) null else bytes.toString(Charsets.ISO_8859_1)
            if (b == '\n'.code) break
            if (b != '\r'.code) bytes.write(b)
            if (bytes.size() > MAX_LINE) return null
        }
        return bytes.toString(Charsets.ISO_8859_1)
    }

    private const val MAX_TARGETS = 8
    private const val MAX_LINE = 16 * 1024
    private const val BUFFER_SIZE = 64 * 1024
    private const val RETRY_WINDOW_MS = 12_000L
    private const val RETRY_BASE_MS = 300L
    private const val RETRY_MAX_MS = 1_500L
    private val RETRY_CODES = setOf(403, 429, 456, 458, 502, 503, 504, 509)
}
