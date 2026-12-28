package com.aaron.nasmoviestv.repo

import com.aaron.nasmoviestv.core.VideoFiles
import com.aaron.nasmoviestv.core.recording.RecordingFileNamer
import com.aaron.nasmoviestv.core.recording.SavedDestination
import com.aaron.nasmoviestv.storage.Destinations
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.UUID

data class DownloadTask(
    val id: String, val title: String, val destinationLabel: String, val bytes: Long = 0, val total: Long = 0,
    val status: Status = Status.QUEUED, val message: String? = null,
) {
    enum class Status { QUEUED, RUNNING, DONE, FAILED, CANCELLED }
    val progress get() = if (total > 0) bytes.toFloat() / total else 0f
    val isActive get() = status == Status.QUEUED || status == Status.RUNNING
}

/** Copies a Real-Debrid file (direct HTTPS link from /unrestrict/link) to the Shield drive or the NAS. */
class DownloadEngine(private val destinations: Destinations, private val http: OkHttpClient, private val scope: CoroutineScope) {
    val tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    private val jobs = HashMap<String, Job>()
    var onChange: (() -> Unit)? = null
    var onFinished: (() -> Unit)? = null

    val activeCount get() = tasks.value.count { it.isActive }

    private fun update(id: String, f: (DownloadTask) -> DownloadTask) {
        tasks.value = tasks.value.map { if (it.id == id) f(it) else it }
        onChange?.invoke()
    }

    fun enqueue(url: String, fileName: String, dest: SavedDestination, folder: String = "Real-Debrid"): String {
        val id = UUID.randomUUID().toString()
        tasks.value = tasks.value + DownloadTask(id, fileName, destinations.describe(dest))
        onChange?.invoke()
        jobs[id] = scope.launch(Dispatchers.IO) {
            update(id) { it.copy(status = DownloadTask.Status.RUNNING) }
            try {
                http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) error("HTTP ${r.code}")
                    val body = r.body ?: error("Empty response")
                    val total = body.contentLength()
                    val safe = RecordingFileNamer.sanitize(fileName, 180).let { if (VideoFiles.fileExtension(it).isEmpty()) "$it.mkv" else it }
                    val opened = destinations.open(dest, "$folder/$safe", r.header("Content-Type") ?: "application/octet-stream")
                    opened.stream.use { out ->
                        val input = body.byteStream()
                        val buf = ByteArray(1 shl 20)
                        var done = 0L; var lastUi = 0L
                        while (isActive) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (System.currentTimeMillis() - lastUi > 1000) { lastUi = System.currentTimeMillis(); val d = done; update(id) { it.copy(bytes = d, total = total) } }
                        }
                        if (!isActive) { update(id) { it.copy(status = DownloadTask.Status.CANCELLED) }; return@launch }
                        update(id) { it.copy(bytes = done, total = if (total > 0) total else done, status = DownloadTask.Status.DONE, message = "Saved to ${opened.display}") }
                    }
                }
                onFinished?.invoke()
            } catch (e: Exception) {
                update(id) { it.copy(status = if (isActive) DownloadTask.Status.FAILED else DownloadTask.Status.CANCELLED, message = e.message) }
            }
        }
        return id
    }

    fun cancel(id: String) { jobs.remove(id)?.cancel(); update(id) { it.copy(status = DownloadTask.Status.CANCELLED) } }
    fun clearFinished() { tasks.value = tasks.value.filter { it.isActive }; onChange?.invoke() }
}
