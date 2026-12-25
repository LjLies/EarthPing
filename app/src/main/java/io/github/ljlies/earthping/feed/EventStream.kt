package io.github.ljlies.earthping.feed

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.zip.GZIPInputStream

/**
 * Reads one Server-Sent Events response on a thread of its own. It carries messages one way only,
 * so nothing can ask the server for a sign of life: it is alive as long as something arrives, and
 * servers send a comment now and then for that purpose.
 */
internal class EventStream(
    private val url: String,
    private val onOpen: () -> Unit,
    /** Anything arrived, a comment included. */
    private val onActivity: () -> Unit,
    private val onMessage: (String) -> Unit,
    private val onClosed: (String) -> Unit,
) {
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var closed = false

    fun open() {
        Thread({ onClosed(read()) }, "feed-sse").apply { isDaemon = true }.start()
    }

    /** Also unblocks a pending read, so call it off the main thread. */
    fun close() {
        closed = true
        connection?.disconnect()
    }

    /** Returns why it ended. */
    private fun read(): String = try {
        val c = (URL(url).openConnection() as HttpURLConnection).also { connection = it }
        try {
            c.connectTimeout = 15_000
            c.readTimeout = SILENCE_MS.toInt()
            c.useCaches = false
            c.setRequestProperty("Accept", "text/event-stream")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (closed) "closed"
            else if (c.responseCode != 200) "HTTP ${c.responseCode}"
            else if (c.contentType?.startsWith("text/event-stream") != true) "not an event stream (${c.contentType})"
            else {
                onOpen()
                events(c.inputStream)
                "closed by the server"
            }
        } finally {
            c.disconnect()
        }
    } catch (e: Exception) {
        // Besides IOException, some Android versions throw others when disconnected during a read.
        "${e.javaClass.simpleName}: ${e.message}"
    }

    private fun events(input: InputStream) {
        val reader = input.bufferedReader()
        val data = StringBuilder()
        while (!closed) {
            val line = reader.readLine() ?: return
            onActivity()
            when {
                line.isEmpty() -> {
                    if (data.isNotEmpty()) decode(data.toString())?.let(onMessage)
                    data.setLength(0)
                }
                line.startsWith("data:") -> {
                    if (data.length + line.length > MAX_CHARS) throw IOException("message too long")
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.substring(5).removePrefix(" "))
                }
            }
        }
    }

    companion object {
        /** Dead after this long without a byte, as ExpTech recommends (it sends a comment every 30 s). */
        const val SILENCE_MS = 90_000L
        private const val MAX_CHARS = 2 * 1024 * 1024

        /** JSON as it is, or gzipped and in Base64 as ExpTech sends it. Null for anything else. */
        fun decode(data: String): String? {
            if (data.trimStart().startsWith("{")) return data
            return try {
                val out = ByteArrayOutputStream()
                GZIPInputStream(ByteArrayInputStream(Base64.getDecoder().decode(data.trim()))).use { gzip ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val n = gzip.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        if (out.size() > MAX_CHARS) return null
                    }
                }
                out.toString("UTF-8").also { JSONObject(it) }
            } catch (e: Exception) {
                null
            }
        }
    }
}
