package com.aaron.nasmoviestv.storage

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.aaron.nasmoviestv.core.FolderRole
import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.NasPath
import com.aaron.nasmoviestv.core.VideoFiles
import com.aaron.nasmoviestv.core.recording.SavedDestination
import com.aaron.nasmoviestv.data.SecureStore
import com.aaron.nasmoviestv.data.SettingsStore
import com.aaron.nasmoviestv.smb.SmbClient
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** A file opened for writing at a destination, plus where it ended up (for the Recorded list / library). */
class OpenedFile(
    val stream: OutputStream,
    val display: String,
    val nasPath: String? = null,
    val sourceId: String? = null,
    val contentUri: String? = null,
    val filePath: String? = null,
)

/** A place on the Shield we can write to without any permission: the app's media folder on each volume. */
data class DriveOption(val label: String, val path: String, val removable: Boolean, val freeBytes: Long)

/**
 * Recording / download destinations: the Shield's attached USB drive (SAF folder picked by the user, or the
 * app's own media folder on the drive, which needs no permission) or the NAS over SMB.
 */
class Destinations(private val context: Context, private val settings: SettingsStore, private val secure: SecureStore) {

    /** Volumes with a writable app media folder. Index 0 is internal storage; removable USB drives follow. */
    fun drives(): List<DriveOption> {
        val sm = context.getSystemService(StorageManager::class.java)
        @Suppress("DEPRECATION")
        val dirs = context.externalMediaDirs.filterNotNull()
        return dirs.mapNotNull { dir ->
            runCatching {
                dir.mkdirs()
                val removable = Environment.isExternalStorageRemovable(dir)
                val vol = sm.getStorageVolume(dir)
                val name = vol?.getDescription(context) ?: if (removable) "USB drive" else "Shield internal storage"
                DriveOption(name, File(dir, "Recordings").path, removable, StatFs(dir.path).availableBytes)
            }.getOrNull()
        }.sortedByDescending { it.removable }
    }

    fun smbClient(sourceId: String?): SmbClient? {
        val src = settings.value.sources.firstOrNull { it.id == sourceId } ?: settings.value.sources.firstOrNull() ?: return null
        return SmbClient(src, secure.get(SecureStore.smbPassword(src.id)))
    }

    fun describe(d: SavedDestination?): String = when {
        d == null -> "Ask every time"
        d.label.isNotEmpty() -> d.label
        d.kind == SavedDestination.Kind.NAS -> "NAS ${d.folder ?: "/Recordings"}"
        else -> "Shield drive"
    }

    /** Opens `relative` ("Show/Show - S01E02.ts") at the destination; creates folders; never overwrites. */
    fun open(d: SavedDestination, relative: String, mime: String = "video/mp2t"): OpenedFile = when (d.kind) {
        SavedDestination.Kind.NAS -> {
            val smb = smbClient(d.sourceId) ?: throw IOException("Set up the NAS in Settings first.")
            val path = smb.uniquePath(NasPath.join(d.folder ?: "/Recordings", relative))
            OpenedFile(smb.openOutput(path), "NAS ${smb.source.share}$path", nasPath = path, sourceId = smb.source.id)
        }
        SavedDestination.Kind.SHIELD_DRIVE -> when {
            d.treeUri != null -> openTree(Uri.parse(d.treeUri), relative, mime)
            d.filePath != null -> {
                var f = File(d.filePath, relative)
                f.parentFile?.mkdirs()
                var n = 2
                val stem = f.nameWithoutExtension; val ext = f.extension
                while (f.exists()) { f = File(f.parentFile, "$stem ($n).$ext"); n++ }
                OpenedFile(f.outputStream().buffered(256 * 1024), f.path, filePath = f.path)
            }
            else -> throw IOException("Pick a folder on the Shield drive first.")
        }
    }

    private fun openTree(tree: Uri, relative: String, mime: String): OpenedFile {
        var dir = DocumentFile.fromTreeUri(context, tree) ?: throw IOException("The Shield drive folder isn't available. Is the drive plugged in?")
        if (!dir.canWrite()) throw IOException("No permission to write to that folder any more. Pick it again in Settings → Recording.")
        val parts = NasPath.components(relative)
        for (folder in parts.dropLast(1)) {
            dir = dir.findFile(folder)?.takeIf { it.isDirectory } ?: dir.createDirectory(folder) ?: throw IOException("Couldn't create folder $folder")
        }
        val name = parts.last()
        var finalName = name; var n = 2
        while (dir.findFile(finalName) != null) { finalName = "${VideoFiles.baseName(name)} ($n).${VideoFiles.fileExtension(name)}"; n++ }
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(VideoFiles.fileExtension(name)) ?: mime
        // createFile appends an extension for known types; pass the stem in that case.
        val doc = dir.createFile(type, finalName) ?: throw IOException("Couldn't create $finalName")
        val out = context.contentResolver.openOutputStream(doc.uri, "w") ?: throw IOException("Couldn't open $finalName")
        return OpenedFile(out.buffered(256 * 1024), "Shield drive/${parts.dropLast(1).joinToString("/")}/${doc.name}", contentUri = doc.uri.toString())
    }

    fun freeBytes(d: SavedDestination): Long? = runCatching {
        when {
            d.kind == SavedDestination.Kind.NAS -> smbClient(d.sourceId)?.freeSpace()?.takeIf { it >= 0 }
            d.filePath != null -> StatFs(File(d.filePath).apply { mkdirs() }.path).availableBytes
            else -> null
        }
    }.getOrNull()

    fun deleteLocal(contentUri: String?, filePath: String?) {
        filePath?.let { File(it).delete() }
        contentUri?.let { runCatching { DocumentFile.fromSingleUri(context, Uri.parse(it))?.delete() } }
    }

    /** Video files saved on the Shield (destinations in use) → library items with sourceId "shield". */
    fun scanShield(): List<LibraryItem> {
        val out = mutableListOf<LibraryItem>()
        val dests = listOfNotNull(settings.value.recorder.defaultDestination, settings.value.recorder.apiDestination, settings.value.downloadDestination)
            .filter { it.kind == SavedDestination.Kind.SHIELD_DRIVE }
        val drives = drives()
        val paths = (dests.mapNotNull { it.filePath } + drives.map { it.path } + drives.map { File(File(it.path).parentFile, "Downloads").path }).toSet()
        for (root in paths) {
            // Real-Debrid downloads saved on the Shield are movies; everything else here is a recording.
            val role = if (File(root).name == "Downloads") FolderRole.MOVIES else FolderRole.RECORDINGS
            File(root).walkTopDown().maxDepth(4).filter { it.isFile && VideoFiles.isVideo(it.name) }.forEach { f ->
                out += LibraryItem(SHIELD_FILE, f.path, f.length(), f.lastModified(), role, root)
            }
        }
        for (tree in dests.mapNotNull { it.treeUri }.toSet()) {
            val dir = runCatching { DocumentFile.fromTreeUri(context, Uri.parse(tree)) }.getOrNull() ?: continue
            fun walk(d: DocumentFile, depth: Int, rel: String) {
                for (c in runCatching { d.listFiles() }.getOrDefault(emptyArray())) {
                    val name = c.name ?: continue
                    if (c.isDirectory && depth < 3) walk(c, depth + 1, "$rel/$name")
                    else if (c.isFile && VideoFiles.isVideo(name)) out += LibraryItem(SHIELD_DOC, c.uri.toString(), c.length(), c.lastModified(), FolderRole.RECORDINGS, "/")
                }
            }
            walk(dir, 0, "")
        }
        return out
    }

    companion object {
        /** LibraryItem.sourceId for files on the Shield (path = absolute file path). */
        const val SHIELD_FILE = "shield"
        /** LibraryItem.sourceId for SAF documents (path = content:// URI). */
        const val SHIELD_DOC = "shield-doc"
    }
}
