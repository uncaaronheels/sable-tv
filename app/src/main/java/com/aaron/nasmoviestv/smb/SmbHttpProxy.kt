package com.aaron.nasmoviestv.smb

import fi.iki.elonen.NanoHTTPD
import java.io.InputStream
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Loopback HTTP server that streams NAS files with byte ranges (like the iOS MediaHTTPServer, but bound to 127.0.0.1).
 * Used as a fallback when VLC's own smb:// access can't open a share (e.g. guest-only shares, odd SMB dialects):
 * VLC then plays http://127.0.0.1:<port>/<token>/<id> and seeks with Range requests.
 */
class SmbHttpProxy : NanoHTTPD("127.0.0.1", 0) {
    private data class Entry(val client: SmbClient, val path: String)
    private val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val entries = ConcurrentHashMap<String, Entry>()

    fun urlFor(client: SmbClient, path: String): String {
        if (!isAlive) start(SOCKET_READ_TIMEOUT, true)
        val id = Integer.toHexString((client.source.id + path).hashCode()) + "-" + path.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
        entries[id] = Entry(client, path)
        return "http://127.0.0.1:$listeningPort/$token/$id"
    }

    override fun serve(session: IHTTPSession): Response {
        val parts = session.uri.trim('/').split('/')
        if (parts.size != 2 || parts[0] != token) return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
        val e = entries[parts[1]] ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
        return try {
            val raf = e.client.openRandomAccess(e.path)
            val length = raf.length()
            val range = session.headers["range"]
            var start = 0L; var end = length - 1
            var partial = false
            if (range != null && range.startsWith("bytes=")) {
                val spec = range.removePrefix("bytes=").substringBefore(',')
                val a = spec.substringBefore('-'); val b = spec.substringAfter('-', "")
                if (a.isEmpty()) { start = maxOf(0, length - (b.toLongOrNull() ?: 0)) } else {
                    start = a.toLongOrNull() ?: 0
                    if (b.isNotEmpty()) end = minOf(length - 1, b.toLongOrNull() ?: end)
                }
                if (start >= length) {
                    raf.close()
                    return newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, "").also { it.addHeader("Content-Range", "bytes */$length") }
                }
                partial = true
            }
            raf.seek(start)
            val count = end - start + 1
            val stream = object : InputStream() {
                var left = count
                override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xff }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (left <= 0) return -1
                    val n = raf.read(b, off, minOf(len.toLong(), left).toInt())
                    if (n > 0) left -= n
                    return n
                }
                override fun close() { raf.close() }
            }
            val mime = when (e.path.substringAfterLast('.').lowercase()) { "mp4", "m4v" -> "video/mp4"; "mkv" -> "video/x-matroska"; "ts" -> "video/mp2t"; else -> "application/octet-stream" }
            newFixedLengthResponse(if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK, mime, stream, count).apply {
                addHeader("Accept-Ranges", "bytes")
                if (partial) addHeader("Content-Range", "bytes $start-$end/$length")
            }
        } catch (ex: Exception) {
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, ex.message ?: "error")
        }
    }
}
