package com.aaron.nasmoviestv.repo

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

/** Metadata only, in the app-private cache. Reads never acquire the provider request lock. */
@OptIn(ExperimentalSerializationApi::class)
internal class VodSnapshotCache<T : Any>(
    private val folder: File, private val serializer: KSerializer<T>,
    private val ttlMs: Long = 15 * 60_000L, private val memoryLimit: Int = 20,
) {
    private data class Snapshot<T>(val time: Long, val data: T)
    private val entries = LinkedHashMap<String, Snapshot<T>>(16, .75f, true)
    private val networkLocks = List(16) { Mutex() }
    private val diskLocks = List(16) { Mutex() }
    private val retryAfter = ConcurrentHashMap<String, Long>()
    private fun put(key: String, value: Snapshot<T>) = synchronized(entries) {
        entries[key] = value
        if (entries.size > memoryLimit) entries.remove(entries.keys.first())
    }
    private fun file(key: String) = File(folder, "$key.json")
    private fun index(key: String) = (key.hashCode() and Int.MAX_VALUE) % networkLocks.size

    private suspend fun snapshot(key: String): Snapshot<T>? {
        synchronized(entries) { entries[key] }?.let { return it }
        return diskLocks[index(key)].withLock {
            synchronized(entries) { entries[key] }?.let { return@withLock it }
            val f = file(key)
            val timestamp = f.lastModified()
            if (timestamp <= 0 || System.currentTimeMillis() - timestamp > 7 * 24 * 60 * 60_000L || f.length() !in 1L..MAX_DISK_BYTES) return@withLock null
            runCatching {
                Snapshot(timestamp, f.inputStream().buffered().use { com.aaron.nasmoviestv.core.AppJson.decodeFromStream(serializer, it) }).also { put(key, it) }
            }.getOrNull()
        }
    }

    suspend fun read(key: String): T? = snapshot(key)?.data

    suspend fun refresh(key: String, force: Boolean, fetch: suspend () -> T?): T? {
        val started = System.currentTimeMillis()
        return networkLocks[index(key)].withLock {
            val current = snapshot(key)
            val now = System.currentTimeMillis()
            if (current != null && (current.time > started || !force && now - current.time < ttlMs)) return@withLock current.data
            if (!force && (retryAfter[key] ?: 0L) > now) return@withLock current?.data
            val updated = try { fetch() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
            if (updated == null) {
                if (retryAfter.size > 256) retryAfter.clear()
                retryAfter[key] = System.currentTimeMillis() + 30_000L
                return@withLock current?.data
            }
            retryAfter.remove(key)
            put(key, Snapshot(System.currentTimeMillis(), updated))
            runCatching {
                folder.mkdirs()
                val target = file(key)
                val tmp = File(folder, "$key.${UUID.randomUUID()}.tmp")
                try {
                    tmp.outputStream().buffered().use { com.aaron.nasmoviestv.core.AppJson.encodeToStream(serializer, updated, it) }
                    if (tmp.length() <= MAX_DISK_BYTES) Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } finally { tmp.delete() }
            }
            updated
        }
    }

    companion object {
        private const val MAX_DISK_BYTES = 24L * 1024 * 1024
        fun key(vararg factors: String): String = MessageDigest.getInstance("SHA-256")
            .digest(factors.joinToString("\u0000").toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

        fun sweep(folder: File, totalBytes: Long = 64L * 1024 * 1024) {
            val now = System.currentTimeMillis()
            var keep = 0L
            for (f in folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }) {
                val size = f.length()
                if (f.isFile && (now - f.lastModified() > 7 * 24 * 60 * 60_000L || keep + size > totalBytes)) f.delete()
                else keep += size
            }
        }
    }
}
