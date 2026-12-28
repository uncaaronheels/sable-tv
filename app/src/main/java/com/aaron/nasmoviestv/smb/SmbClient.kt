package com.aaron.nasmoviestv.smb

import com.aaron.nasmoviestv.core.FolderRole
import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.NasPath
import com.aaron.nasmoviestv.core.SmbSource
import com.aaron.nasmoviestv.core.VideoFiles
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbException
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Properties

/**
 * SMB2/3 access with jcifs-ng (browsing, library scans, range reads for the playback proxy, recording uploads).
 * jcifs-ng over smbj: it's the most used pure-Java SMB2/3 client on Android, supports SMB 2.0.2–3.1.1, random-access
 * files (needed for seeking in the HTTP proxy) and NTLMv2/guest logins that the WD My Cloud "Public" share uses.
 */
class SmbClient(val source: SmbSource, private val password: String?) {
    data class Entry(val name: String, val path: String, val isDirectory: Boolean, val size: Long, val modified: Long)

    val context: CIFSContext by lazy {
        val p = Properties().apply {
            setProperty("jcifs.smb.client.minVersion", "SMB202")
            setProperty("jcifs.smb.client.maxVersion", "SMB311")
            setProperty("jcifs.smb.client.responseTimeout", "20000")
            setProperty("jcifs.smb.client.soTimeout", "35000")
            setProperty("jcifs.smb.client.connTimeout", "8000")
            setProperty("jcifs.smb.client.sessionTimeout", "60000")
            setProperty("jcifs.resolveOrder", "DNS,BCAST")
            setProperty("jcifs.smb.client.dfs.disabled", "true")
            setProperty("jcifs.smb.client.ipcSigningEnforced", "false")
        }
        val base = BaseContext(PropertyConfiguration(p))
        if (source.username.isBlank()) base.withGuestCrendentials()
        else base.withCredentials(NtlmPasswordAuthenticator(source.domain.ifBlank { null }, source.username, password ?: ""))
    }

    fun file(path: String, folder: Boolean = false) = SmbFile(source.jcifsUrl(path, folder), context)

    suspend fun list(path: String): List<Entry> = io {
        file(path, true).listFiles().map { f ->
            val name = f.name.trimEnd('/')
            Entry(name, NasPath.join(path, name), f.isDirectory, if (f.isDirectory) 0 else f.length(), f.lastModified())
        }.filter { !(it.isDirectory && VideoFiles.shouldSkipFolder(it.name)) }
    }

    /** Recursive scan of one library folder (depth-limited) → video files. */
    suspend fun scan(folder: String, role: FolderRole, maxDepth: Int = 6): List<LibraryItem> = io {
        val out = mutableListOf<LibraryItem>()
        fun walk(path: String, depth: Int) {
            val files = try { file(path, true).listFiles() } catch (e: SmbException) { if (depth == 0) throw e else return }
            for (f in files) {
                val name = f.name.trimEnd('/')
                val p = NasPath.join(path, name)
                if (f.isDirectory) { if (depth < maxDepth && !VideoFiles.shouldSkipFolder(name)) walk(p, depth + 1) }
                else if (VideoFiles.isVideo(name)) out += LibraryItem(source.id, p, f.length(), f.lastModified(), role, NasPath.normalize(folder))
            }
        }
        walk(NasPath.normalize(folder), 0)
        out
    }

    suspend fun testConnection(): String = io {
        probe()
        val root = SmbFile("smb://${source.host}/${source.share}/", context)
        root.listFiles()
        "Connected to ${source.share} on ${source.host}."
    }

    fun probe() {
        try { Socket().use { it.connect(InetSocketAddress(source.host, 445), 6000) } }
        catch (e: UnknownHostException) { throw IOException("Can't find \"${source.host}\". Check the NAS address.") }
        catch (e: SocketTimeoutException) { throw IOException("Can't reach the NAS at ${source.host}. Is it on, and is the Shield on the same network?") }
        catch (e: ConnectException) { throw IOException("The NAS answered, but file sharing (SMB) seems to be off.") }
    }

    fun openRandomAccess(path: String): SmbRandomAccessFile = SmbRandomAccessFile(file(path), "r")
    fun openInput(path: String): InputStream = file(path).openInputStream()
    fun length(path: String): Long = file(path).length()

    /** Creates parent folders and opens the file for writing (recordings/downloads to the NAS). */
    fun openOutput(path: String): OutputStream {
        val parent = file(NasPath.parent(path), true)
        if (!parent.exists()) parent.mkdirs()
        return file(path).openOutputStream(false)
    }

    fun exists(path: String) = file(path).exists()
    fun delete(path: String) { file(path).delete() }
    fun freeSpace(): Long = runCatching { SmbFile("smb://${source.host}/${source.share}/", context).diskFreeSpace }.getOrDefault(-1)

    /** Unique name: "Show - 2026.ts" → "Show - 2026 (2).ts" when taken. */
    fun uniquePath(path: String): String {
        if (!exists(path)) return path
        val parent = NasPath.parent(path); val name = NasPath.lastComponent(path)
        val stem = VideoFiles.baseName(name); val ext = VideoFiles.fileExtension(name)
        var n = 2
        while (true) { val p = NasPath.join(parent, "$stem ($n).$ext"); if (!exists(p)) return p; n++ }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try { block() } catch (e: SmbException) { throw IOException(friendly(e), e) }
    }

    companion object {
        fun friendly(e: SmbException): String {
            val m = (e.message ?: "").lowercase()
            return when {
                "logon failure" in m || "access_denied" in m && "logon" in m -> "Wrong user name or password for the NAS."
                "bad_network_name" in m || "network name cannot be found" in m -> "Share not found. Check the share name (for example Public)."
                "access is denied" in m || "access_denied" in m -> "No permission. Give your NAS user access to the share."
                "cannot find the file" in m || "object_name_not_found" in m || "path not found" in m -> "That folder doesn't exist on the NAS."
                "connection" in m || "timed out" in m || "timeout" in m -> "Can't reach the NAS. Is it on and on the same network?"
                else -> e.message ?: "SMB error"
            }
        }
    }
}
