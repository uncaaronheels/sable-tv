package com.aaron.nasmoviestv.repo

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import android.util.Log
import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.livetv.ResolvedPlaylist
import com.aaron.nasmoviestv.core.recording.JobStatus
import com.aaron.nasmoviestv.core.recording.RecordedItem
import com.aaron.nasmoviestv.core.recording.RecorderApi
import com.aaron.nasmoviestv.core.recording.RecorderBackend
import com.aaron.nasmoviestv.core.recording.RecorderSettings
import com.aaron.nasmoviestv.core.recording.RecordingFileNamer
import com.aaron.nasmoviestv.core.recording.RecordingJob
import com.aaron.nasmoviestv.core.recording.RecordingRule
import com.aaron.nasmoviestv.core.recording.RecordingScheduler
import com.aaron.nasmoviestv.core.recording.SavedDestination
import com.aaron.nasmoviestv.core.recording.ScheduleException
import com.aaron.nasmoviestv.core.recording.StreamRecorder
import com.aaron.nasmoviestv.data.SettingsStore
import com.aaron.nasmoviestv.storage.Destinations
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * The recording engine running ON THE SHIELD (port of the Mac's RecorderService): rules → jobs (series expansion,
 * padding, back-to-back trimming, conflict flags), starts/stops StreamRecorders, writes to the chosen destination
 * (Shield USB drive or NAS), keeps the Recorded list. Driven by [tick] from the foreground RecorderService, which
 * AlarmManager wakes exactly at the next start time. Also the backend of the iPhone pairing API.
 */
class RecorderEngine(
    private val context: Context,
    private val settings: SettingsStore,
    private val destinations: Destinations,
    private val liveTv: LiveTvRepository,
    private val scope: CoroutineScope,
) : RecorderBackend {
    @Serializable
    data class State(
        val rules: List<RecordingRule> = emptyList(),
        val jobs: List<RecordingJob> = emptyList(),
        val recorded: List<RecordedItem> = emptyList(),
    )

    private val lock = Any()
    private val stateFile = File(context.filesDir, "recorder-state.json")
    private val atomicStateFile = AtomicFile(stateFile)
    private val _persistenceError = MutableStateFlow<String?>(null)
    val persistenceError: StateFlow<String?> = _persistenceError
    private var unreadableState = false
    val stagingDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "In Progress").apply { mkdirs() }
    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state
    private val active = ConcurrentHashMap<String, StreamRecorder>()
    @Volatile private var lastExpansion = 0L
    @Volatile private var lastGuideCheck = 0L
    /** Called after every change so the service can re-arm the exact alarm / update its notification. */
    var onChange: (() -> Unit)? = null

    val activeCount get() = active.size
    private val playerSessions = java.util.concurrent.atomic.AtomicInteger()
    fun playerOpened() {
        playerSessions.incrementAndGet()
        active.values.forEach { it.releaseStandby() }
    }
    fun playerClosed() { playerSessions.decrementAndGet() }
    val serverName: String get() = "${Build.MODEL ?: "Shield"} (Sable Sports)"

    private fun load(): State {
        if (!stateFile.exists() && !File(stateFile.path + ".bak").exists()) return State()
        val s = try {
            AppJson.decodeFromString(State.serializer(), atomicStateFile.readFully().toString(Charsets.UTF_8))
        } catch (e: Exception) {
            unreadableState = true
            _persistenceError.value = "The recording schedule could not be read. Existing recording data has been preserved."
            Log.e("RecorderEngine", "Cannot read recording state", e)
            return State()
        }
        // Anything "recording" when the app died was interrupted.
        // Like the iPhone fix: keep whatever was already written (a partial recording) instead of losing it.
        val recovered = mutableListOf<RecordedItem>()
        val jobs = s.jobs.map { j ->
            if (j.status != JobStatus.RECORDING) return@map j
            val path = j.filePath
            val staged = path?.let { isStaged(it) } == true
            val isContent = path?.startsWith("content:") == true
            val dest = j.destination ?: settings.value.recorder.defaultDestination
            val local = path?.takeIf { staged || (!isContent && (dest?.kind == SavedDestination.Kind.SHIELD_DRIVE || File(it).isFile)) }
            val size = local?.let { File(it).length() } ?: j.bytes ?: 0L
            val result = if (j.cancelledByUser) JobStatus.CANCELLED else JobStatus.FAILED
            val pending = staged && size > 0 && dest != null && !j.cancelledByUser
            val status = if (pending) JobStatus.UPLOADING else result
            val msg = "Partial recording — interrupted (the Shield restarted or the app was stopped)."
            recovered += item(j, size, status, msg).copy(
                nasPath = path?.takeIf { local == null && !isContent }, localPath = local,
                contentUri = path?.takeIf { isContent }, sourceId = dest?.sourceId)
            j.copy(status = status, bytes = size, message = msg, captureStatus = result, captureMessage = msg)
        }
        val now = Instant.now()
        val continuations = s.jobs.filter { it.status == JobStatus.RECORDING }.mapNotNull { interrupted ->
            val part = 1 + s.jobs.count { it.ruleID == interrupted.ruleID }
            RecordingScheduler.continuation(interrupted, now, part)
        }
        val restored = s.copy(jobs = continuations + jobs, recorded = s.recorded.filter { r -> recovered.none { it.id == r.id } } + recovered)
        if (recovered.isNotEmpty()) runCatching { persist(restored) }.onFailure { reportSaveFailure(it) }
        return restored
    }

    private fun isStaged(path: String): Boolean = File(path).parentFile == stagingDir

    private fun persist(next: State) {
        val data = AppJson.encodeToString(State.serializer(), next).toByteArray(Charsets.UTF_8)
        val output = atomicStateFile.startWrite()
        try { output.write(data); atomicStateFile.finishWrite(output) }
        catch (e: Exception) { atomicStateFile.failWrite(output); throw e }
        // AtomicFile logs some platform I/O failures instead of propagating them.
        if (!atomicStateFile.readFully().contentEquals(data)) throw IOException("Recording state write was not committed.")
    }

    private fun reportSaveFailure(e: Throwable) {
        _persistenceError.value = "Could not save the recording schedule. Please check device storage."
        Log.e("RecorderEngine", "Cannot save recording state", e)
    }

    private val rs: RecorderSettings get() = settings.value.recorder

    private fun mutate(block: (State) -> State) {
        synchronized(lock) {
            if (unreadableState) throw IOException(_persistenceError.value)
            val next = block(_state.value)
            val jobs = RecordingScheduler.flagConflicts(RecordingScheduler.trimBackToBack(next.jobs), rs.maxSimultaneousStreams)
            val saved = next.copy(jobs = jobs)
            if (saved == _state.value) return
            try { persist(saved) }
            catch (e: Exception) { reportSaveFailure(e); throw e }
            _state.value = saved
            _persistenceError.value = null
            jobs.filter { it.status == JobStatus.RECORDING }.forEach { active[it.id]?.updateDeadline(it.recordEnd) }
        }
        runCatching { onChange?.invoke() }.onFailure { Log.e("RecorderEngine", "Cannot update recorder alarm", it) }
    }

    private fun updateJob(id: String, f: (RecordingJob) -> RecordingJob) = mutate { s -> s.copy(jobs = s.jobs.map { if (it.id == id) f(it) else it }) }

    // ---- RecorderBackend (also used by the TV UI directly) ------------------------------------------

    private fun destinationKind(): RecorderApi.Destination {
        val d = rs.apiDestination ?: rs.defaultDestination
        return when {
            d?.kind == SavedDestination.Kind.NAS -> RecorderApi.Destination.NAS
            d?.kind == SavedDestination.Kind.SHIELD_DRIVE -> RecorderApi.Destination.LOCAL_FOLDER
            settings.value.sources.isNotEmpty() -> RecorderApi.Destination.NAS
            else -> RecorderApi.Destination.NOT_SET
        }
    }

    private fun storage(): RecorderApi.Storage? {
        val d = rs.apiDestination ?: rs.defaultDestination ?: return null
        val free = destinations.freeBytes(d) ?: return null
        return RecorderApi.Storage(total = free, free = free)
    }

    override fun status(): RecorderApi.Status {
        val s = _state.value
        return RecorderApi.Status(serverName, RecorderApi.VERSION, s.jobs.count { it.status == JobStatus.RECORDING }, s.jobs.count { it.status == JobStatus.SCHEDULED },
            liveTv.channelCount(), liveTv.status.value.lastRefresh, rs, storage(), destinationKind())
    }

    override fun overview(): RecorderApi.Overview {
        val s = _state.value
        val upcoming = s.jobs.filter { it.status == JobStatus.SCHEDULED || it.status == JobStatus.RECORDING || it.status == JobStatus.UPLOADING }.sortedBy { it.recordStart }
        return RecorderApi.Overview(upcoming, s.recorded.sortedByDescending { it.recordedAt }, s.rules, RecordingScheduler.conflicts(s.jobs, rs.maxSimultaneousStreams), rs, storage(), destinationKind())
    }

    /** Jobs this rule would create (for the conflict warning before scheduling). */
    fun preview(rule: RecordingRule): RecorderApi.ScheduleResponse = addRule(rule, dryRun = true)

    // Serialize the conflict check with the write, including requests from the TV.
    fun addRemote(rule: RecordingRule): RecordingJob = synchronized(lock) {
        val check = preview(rule)
        val job = check.jobs.singleOrNull() ?: throw ScheduleException("No recording created.")
        if (check.conflictsWith.isNotEmpty()) throw ScheduleException("Stream limit reached. Check overlapping recordings or turn off extra time.")
        if (_state.value.jobs.any { it.status.isActive && it.channelKey == job.channelKey &&
                it.programmeStart < job.programmeEnd && it.programmeEnd > job.programmeStart })
            throw ScheduleException("This channel already has an overlapping recording.")
        val saved = addRule(rule, false).jobs.single()
        _state.value.jobs.first { it.id == saved.id }
    }

    override fun addRule(rule: RecordingRule, dryRun: Boolean): RecorderApi.ScheduleResponse = synchronized(lock) {
        var r = rule
        if (r.destination == null) r = r.copy(destination = rs.apiDestination ?: rs.defaultDestination)
        if (r.kind == RecordingRule.Kind.SERIES && r.epgID == null) r = r.copy(epgID = liveTv.epgIdBlocking(r.channelKey) ?: r.programme?.channelID)
        val s = _state.value
        if (s.rules.any { it.kind == r.kind && it.channelKey == r.channelKey && RecordingScheduler.normalizeTitle(it.title) == RecordingScheduler.normalizeTitle(r.title) &&
                    (it.kind == RecordingRule.Kind.SERIES || it.programme?.start == r.programme?.start) }) throw ScheduleException("That's already scheduled.")
        val now = Instant.now()
        val p = r.programme
        if (r.kind == RecordingRule.Kind.ONCE && p != null && !(p.stop ?: p.start.plusSeconds(3600)).isAfter(now)) throw ScheduleException("That programme has already ended.")
        val newJobs = expand(listOf(r), s.jobs, now)
        val conflicts = mutableListOf<RecordingJob>()
        for (j in newJobs) for (c in RecordingScheduler.conflictsIfAdded(j, s.jobs + newJobs.filter { it.id != j.id }, rs.maxSimultaneousStreams))
            if (conflicts.none { it.id == c.id } && newJobs.none { it.id == c.id }) conflicts += c
        if (!dryRun) mutate { st -> st.copy(rules = st.rules + r, jobs = st.jobs + newJobs) }
        RecorderApi.ScheduleResponse(r, newJobs, conflicts)
    }

    override fun removeRule(id: String): Boolean = synchronized(lock) {
        val s = _state.value
        if (s.rules.none { it.id == id }) return@synchronized false
        mutate { st -> st.copy(rules = st.rules.filter { it.id != id }, jobs = st.jobs.map {
            if (it.ruleID != id || !it.status.isActive) it else it.copy(cancelledByUser = true,
                status = if (it.status == JobStatus.SCHEDULED) JobStatus.CANCELLED else it.status)
        }) }
        s.jobs.filter { it.ruleID == id && it.status == JobStatus.RECORDING }.forEach { active[it.id]?.cancel() }
        true
    }

    override fun cancelJob(id: String): Boolean = synchronized(lock) {
        val s = _state.value
        val job = s.jobs.firstOrNull { it.id == id } ?: return@synchronized false
        if (!job.status.isActive && job.status != JobStatus.UPLOADING) return@synchronized false
        val rule = s.rules.firstOrNull { it.id == job.ruleID }
        val delivering = job.status == JobStatus.UPLOADING
        val msg = if (delivering) "Delivery cancelled — recording kept on the Shield." else null
        mutate { st ->
            st.copy(jobs = st.jobs.map { if (it.id == id) it.copy(cancelledByUser = true,
                status = if (it.status == JobStatus.RECORDING) JobStatus.RECORDING else JobStatus.CANCELLED,
                message = msg ?: "Cancelled by request.") else it },
                recorded = if (delivering) {
                    val saved = st.recorded.firstOrNull { it.id == id }
                        ?: item(job, job.bytes ?: job.filePath?.let { File(it).length() } ?: 0L, JobStatus.CANCELLED, job.message).copy(localPath = job.filePath)
                    st.recorded.filter { it.id != id } + saved.copy(status = JobStatus.CANCELLED,
                        message = listOfNotNull(saved.message, msg).joinToString(" "))
                } else st.recorded,
                rules = if (rule?.kind == RecordingRule.Kind.ONCE) st.rules.filter { it.id != job.ruleID } else st.rules)
        }
        active[id]?.cancel()
        true
    }

    override fun deleteRecorded(id: String, deleteFile: Boolean): Boolean {
        val item = _state.value.recorded.firstOrNull { it.id == id } ?: return false
        mutate { st -> st.copy(recorded = st.recorded.filter { r -> r.id != id }, jobs = st.jobs.map { j ->
            if (j.id != id) j else if (j.status == JobStatus.UPLOADING) j.copy(status = JobStatus.CANCELLED, cancelledByUser = true)
            else if (j.status == JobStatus.FAILED) j.copy(problemDismissed = true) else j
        }) }
        if (deleteFile) scope.launch(Dispatchers.IO) {
            destinations.deleteLocal(item.contentUri, item.localPath)
            if (item.nasPath != null) runCatching { storedNas(item.sourceId)?.delete(item.nasPath) }
        }
        return true
    }

    override fun updateSettings(settings: RecorderSettings) {
        val old = rs
        // The iPhone doesn't know the Shield-only fields: keep them.
        this.settings.update { it.copy(recorder = settings.copy(defaultDestination = settings.defaultDestination ?: old.defaultDestination, apiDestination = settings.apiDestination ?: old.apiDestination)) }
        if (old.padding != settings.padding) mutate { st ->
            st.copy(jobs = st.jobs.map { j ->
                if (j.status != JobStatus.SCHEDULED) j else {
                    val pad = st.rules.firstOrNull { it.id == j.ruleID }?.padding ?: settings.padding
                    val (a, b) = RecordingScheduler.paddedWindow(j.programmeStart, j.programmeEnd, pad)
                    j.copy(recordStart = a, recordEnd = b)
                }
            })
        } else mutate { it }
    }

    override fun syncPlaylists(playlists: List<ResolvedPlaylist>) = liveTv.importFromPhone(playlists)

    // ---- Engine -----------------------------------------------------------------------------------------

    private fun expand(rules: List<RecordingRule>, existing: List<RecordingJob>, now: Instant): List<RecordingJob> =
        RecordingScheduler.expand(rules, existing, now, rs.padding,
            programmes = { epg -> liveTv.programmesBlocking(epg, now, now.plusSeconds(14 * 24 * 3600)) },
            channelResolver = { key -> liveTv.channels.value.firstOrNull { it.key == key }?.let { it.streamURL to it.userAgent } })

    // Reservation and persistence share the manual DVR lock. A cancellation vetoes all simulcasts.
    internal fun bookGame(rule: RecordingRule): String = synchronized(lock) {
        val state = _state.value
        val p = requireNotNull(rule.programme)
        val prior = state.jobs.firstOrNull { it.ruleID == rule.id ||
            (it.channelKey in rule.gameFeeds && it.programmeStart == p.start) }
        if (prior != null && (prior.ruleID != rule.id || prior.status != JobStatus.SCHEDULED))
            return@synchronized if (prior.status.isActive) "booked" else "skipped"
        // Retain job identity on a small clock correction. Do not collapse a later doubleheader.
        val shift = state.rules.singleOrNull { old -> old.matchup != null && old.matchup == rule.matchup &&
            old.programme?.let { kotlin.math.abs(it.start.epochSecond - p.start.epochSecond) <= 900 } == true }
        val replace = prior ?: shift?.let { old -> state.jobs.singleOrNull { it.ruleID == old.id } }
        if (replace != null && replace.status != JobStatus.SCHEDULED)
            return@synchronized if (replace.status.isActive) "booked" else "skipped"
        if (replace != null && state.jobs.count { it.ruleID == replace.ruleID } > 1) return@synchronized "booked"
        val previous = state.rules.firstOrNull { it.id == replace?.ruleID }
        val updated = if (previous == null) rule else rule.copy(createdAt = previous.createdAt, destination = previous.destination)
        val rest = state.jobs.filterNot { it.id == replace?.id }
        val raw = expand(listOf(updated), rest, Instant.now()).singleOrNull() ?: return@synchronized "skipped"
        val candidate = if (replace == null) raw else raw.copy(id = replace.id)
        val padded = RecordingScheduler.trimBackToBack(rest + candidate)
        val added = padded.first { it.id == candidate.id }
        if (RecordingScheduler.conflictsIfAdded(added, padded.filterNot { it.id == candidate.id },
                rs.maxSimultaneousStreams).isNotEmpty()) return@synchronized "conflict"
        if (previous != updated || replace != added)
            mutate { it.copy(rules = it.rules.filterNot { r -> r.id == previous?.id } + updated, jobs = rest + candidate) }
        "booked"
    }

    fun expandSeries() = synchronized(lock) {
        if (unreadableState) return@synchronized
        val created = expand(_state.value.rules, _state.value.jobs, Instant.now())
        if (created.isNotEmpty()) mutate { it.copy(jobs = it.jobs + created) }
        lastExpansion = System.currentTimeMillis()
    }

    /** Call every ~15 s while the service runs (and on every alarm). */
    fun tick() = synchronized(lock) {
        if (unreadableState) return@synchronized
        finishing.values.forEach { complete(it) }
        val now = Instant.now()
        if (System.currentTimeMillis() - lastExpansion > 10 * 60_000) runCatching { expandSeries() }
        val s = _state.value
        val plan = RecordingScheduler.actions(s.jobs, s.rules, now, rs.maxSimultaneousStreams)
        if (plan.skip.isNotEmpty()) mutate { st ->
            val missed = st.jobs.filter { it.id in plan.skip && it.status == JobStatus.SCHEDULED }
            val message = "Missed: there was no available recorder before the scheduled end."
            st.copy(jobs = st.jobs.map { if (it.id in plan.skip) it.copy(status = JobStatus.FAILED, message = message) else it },
                recorded = st.recorded.filter { r -> missed.none { it.id == r.id } } + missed.map { item(it, 0, JobStatus.FAILED, message) })
        }
        plan.stop.forEach { active[it]?.cancel() }
        plan.start.mapNotNull { id -> s.jobs.firstOrNull { it.id == id } }.filter { !active.containsKey(it.id) }.forEach { start(it) }
        val cutoff = now.minusSeconds(2 * 24 * 3600)
        if (s.jobs.any { !it.status.isActive && it.status != JobStatus.UPLOADING && it.recordEnd.isBefore(cutoff) })
            mutate { st -> st.copy(jobs = st.jobs.filter { it.status.isActive || it.status == JobStatus.UPLOADING || !it.recordEnd.isBefore(cutoff) }) }
        retryUploads()
    }

    fun nextWakeup(): Instant? = RecordingScheduler.nextWakeup(_state.value.jobs, Instant.now())

    private val hasSeries get() = _state.value.rules.any { it.kind == RecordingRule.Kind.SERIES }
    private val hasUploads get() = _state.value.jobs.any { it.status == JobStatus.UPLOADING }
    private fun guideCheckAt(): Instant? = if (hasSeries || settings.value.sports.autoTeams.isNotEmpty()) Instant.ofEpochMilli(lastGuideCheck + GUIDE_CHECK_MS) else null
    private fun uploadRetryAt(): Instant? = if (!hasUploads) null else Instant.ofEpochMilli(
        if (retrying.isEmpty()) lastRetry + UPLOAD_RETRY_MS
        else maxOf(lastRetry + UPLOAD_RETRY_MS, System.currentTimeMillis() + UPLOAD_RETRY_MS))

    fun claimGuideCheck(): Boolean = synchronized(lock) {
        if (guideCheckAt()?.isAfter(Instant.now()) != false) return@synchronized false
        lastGuideCheck = System.currentTimeMillis()
        true
    }

    fun nextServiceWakeup(): Instant? = if (unreadableState) null else
        RecordingScheduler.nextServiceWakeup(_state.value.jobs, Instant.now(), guideCheckAt(), uploadRetryAt())

    val needsService: Boolean get() {
        if (unreadableState) return false
        val now = Instant.now()
        return active.isNotEmpty() || retrying.isNotEmpty() || guideCheckAt()?.isAfter(now) == false || uploadRetryAt()?.isAfter(now) == false ||
            _state.value.jobs.any { it.status == JobStatus.RECORDING || it.status == JobStatus.SCHEDULED && !it.recordStart.isAfter(now.plusSeconds(120)) }
    }

    /** Default Recording Location: Shield internal storage (Settings → Recording Location can pick USB or the NAS). */
    private fun destinationFor(job: RecordingJob): SavedDestination? = job.destination ?: rs.defaultDestination
        ?: destinations.drives().firstOrNull { !it.removable }?.let { SavedDestination(SavedDestination.Kind.SHIELD_DRIVE, filePath = it.path, label = "Shield internal storage") }
        ?: settings.value.sources.firstOrNull()?.let { SavedDestination(SavedDestination.Kind.NAS, sourceId = it.id, folder = rs.nasFolder, label = "NAS ${it.share}${rs.nasFolder}") }

    private fun start(job: RecordingJob) {
        active.values.forEach { it.releaseStandby() }
        val dest = destinationFor(job)
        var opened: com.aaron.nasmoviestv.storage.OpenedFile? = null
        var staged: File? = null
        var problem: String? = null
        val recorder = StreamRecorder(job.streamURL, job.userAgent, job.recordEnd) { fmt ->
            val rel = RecordingFileNamer.relativePath(job, fmt.ext)
            val destinationFile = try {
                if (dest != null) openDestination(dest, rel, if (fmt == StreamRecorder.Format.TS) "video/mp2t" else "video/mp4") else null
            } catch (e: Exception) {
                problem = "Couldn't write to ${destinations.describe(dest)}; recording on the Shield and will retry."
                null
            }
            if (destinationFile != null) {
                opened = destinationFile
                try { updateJob(job.id) { it.copy(filePath = destinationFile.nasPath ?: destinationFile.filePath ?: destinationFile.contentUri) } }
                catch (e: Exception) { runCatching { destinationFile.stream.close() }; throw e }
                destinationFile.stream
            } else {
                if (dest == null) problem = "No destination set: kept on the Shield."
                val file = File(stagingDir, "${job.id}.${fmt.ext}")
                staged = file
                updateJob(job.id) { it.copy(filePath = file.path) }
                FileOutputStream(file).buffered(256 * 1024)
            }
        }
        updateJob(job.id) { it.copy(status = JobStatus.RECORDING, message = null, destination = dest,
            captureStatus = null, captureMessage = null) }
        active[job.id] = recorder
        scope.launch(Dispatchers.IO) {
            val prefs = settings.value
            if (prefs.recordingBackupFeeds) {
                val rule = state.value.rules.firstOrNull { it.id == job.ruleID }
                val backups = runCatching {
                    if (rule?.matchup == null) liveTv.backupFeeds(job)
                    else liveTv.gameBackups(job, rule)
                }.getOrDefault(emptyList())
                recorder.configureFeeds(job.channelName, backups) {
                    prefs.recordingWarmStandby && settings.value.recordingWarmStandby &&
                        active.size == 1 && playerSessions.get() == 0 && rs.maxSimultaneousStreams >= 2
                }
            }
            val outcome = try { recorder.run() } catch (e: CancellationException) {
                StreamRecorder.Outcome(recorder.bytes, staged?.extension?.let { ext -> StreamRecorder.Format.entries.firstOrNull { it.ext == ext } }, 0, "Recording interrupted.")
            }
            val pending = PendingFinish(job, outcome, opened, staged, problem, dest)
            finishing[job.id] = pending
            active.remove(job.id)
            complete(pending)
        }
    }

    private data class PendingFinish(val job: RecordingJob, val outcome: StreamRecorder.Outcome,
                                     val opened: com.aaron.nasmoviestv.storage.OpenedFile?, val staged: File?,
                                     val problem: String?, val dest: SavedDestination?)
    private val finishing = ConcurrentHashMap<String, PendingFinish>()

    private fun complete(pending: PendingFinish) = synchronized(lock) {
        val (job, outcome, opened, staged, problem, dest) = pending
        if (finishing[job.id] !== pending) return@synchronized
        val local = staged ?: opened?.filePath?.let(::File)
        val bytes = local?.length() ?: outcome.bytes
        val incomplete = listOfNotNull(outcome.error,
            if (bytes < outcome.bytes) "Only $bytes of ${outcome.bytes} bytes were saved." else null,
            if (bytes == 0L) "No data was saved." else null).distinct().joinToString(" ").ifEmpty { null }
        val drops = if (outcome.reconnects > 0) "Stream dropped ${outcome.reconnects}× — there may be short gaps." else null
        try {
            mutate { st ->
                val current = st.jobs.firstOrNull { it.id == job.id } ?: return@mutate st
                val result = when {
                    current.cancelledByUser -> JobStatus.CANCELLED
                    incomplete != null || outcome.format == null -> JobStatus.FAILED
                    else -> JobStatus.COMPLETED
                }
                val note = listOfNotNull(if (current.cancelledByUser) "Recording stopped by request." else null,
                    incomplete?.let { "Partial recording — $it" }, drops, outcome.report).joinToString(" ").ifEmpty { null }
                val pendingDelivery = staged != null && bytes > 0 && dest != null && !current.cancelledByUser
                val status = if (pendingDelivery) JobStatus.UPLOADING else result
                val message = listOfNotNull(note, problem).joinToString(" ").ifEmpty { null }
                val path = staged?.path ?: opened?.nasPath ?: opened?.filePath ?: opened?.contentUri
                st.copy(jobs = st.jobs.map { if (it.id == job.id) it.copy(status = status, bytes = bytes, filePath = path,
                    message = message, captureStatus = result, captureMessage = note) else it },
                    recorded = st.recorded.filter { it.id != job.id } + item(job, bytes, status, message).copy(
                        nasPath = opened?.nasPath, localPath = staged?.path ?: opened?.filePath,
                        contentUri = opened?.contentUri, sourceId = opened?.sourceId))
            }
        } catch (_: Exception) { return@synchronized }
        finishing.remove(job.id)
        // A remote output can have committed some data before throwing on its first write.
        // Delete only files whose local size is known to be zero; preserve unverified remote copies.
        if (bytes == 0L && local != null) scope.launch(Dispatchers.IO) { staged?.delete(); opened?.let { deleteOpened(it) } }
        onFinished?.invoke()
    }

    /** Notified when a recording finishes (library rescan). */
    var onFinished: (() -> Unit)? = null

    private val retrying = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var lastRetry = 0L

    private fun openDestination(dest: SavedDestination, relative: String, mime: String): com.aaron.nasmoviestv.storage.OpenedFile {
        if (dest.kind == SavedDestination.Kind.NAS && dest.sourceId != null && settings.value.sources.none { it.id == dest.sourceId })
            throw IOException("The saved NAS is no longer configured.")
        return destinations.open(dest, relative, mime)
    }

    private fun storedNas(sourceId: String?) = sourceId?.takeIf { id -> settings.value.sources.any { it.id == id } }
        ?.let { destinations.smbClient(it) }

    private fun deleteOpened(o: com.aaron.nasmoviestv.storage.OpenedFile) {
        runCatching { destinations.deleteLocal(o.contentUri, o.filePath) }
        o.nasPath?.let { path -> runCatching { storedNas(o.sourceId)?.delete(path) } }
    }

    private fun deliveryPending(id: String): Boolean = _state.value.jobs.any { it.id == id && it.status == JobStatus.UPLOADING }

    private fun verifyDelivery(o: com.aaron.nasmoviestv.storage.OpenedFile, expected: Long) {
        val actual = when {
            o.filePath != null -> File(o.filePath).length()
            o.nasPath != null -> (storedNas(o.sourceId) ?: throw IOException("The destination is no longer available.")).length(o.nasPath)
            o.contentUri != null -> context.contentResolver.openFileDescriptor(android.net.Uri.parse(o.contentUri), "r")?.use { it.statSize }?.takeIf { it >= 0 }
            else -> null
        }
        if (actual != null && actual != expected) throw IOException("The copied recording is incomplete.")
    }

    /** Staged files (destination was unreachable) are copied to their destination when it's back. */
    private fun retryUploads() {
        if (!hasUploads || System.currentTimeMillis() - lastRetry < UPLOAD_RETRY_MS) return
        lastRetry = System.currentTimeMillis()
        for (j in _state.value.jobs.filter { it.status == JobStatus.UPLOADING && !active.containsKey(it.id) && it.id !in retrying }) {
            val file = j.filePath?.let(::File)
            if (file == null || !file.isFile || file.length() <= 0) {
                if (file != null && (!isStaged(file.path) || file.parentFile?.isDirectory != true)) continue // volume may temporarily be unavailable
                val message = "The staged recording file is missing or empty."
                mutate { st -> st.copy(jobs = st.jobs.map { if (it.id == j.id) it.copy(status = JobStatus.FAILED, message = message) else it },
                    recorded = st.recorded.filter { it.id != j.id } + item(j, 0, JobStatus.FAILED, message)) }
                continue
            }
            val dest = destinationFor(j) ?: continue
            if (!retrying.add(j.id)) continue
            scope.launch(Dispatchers.IO) {
                var opened: com.aaron.nasmoviestv.storage.OpenedFile? = null
                var committed = false
                var committingIndex = false
                try {
                    if (!deliveryPending(j.id)) return@launch
                    val expected = file.length()
                    val o = openDestination(dest, RecordingFileNamer.relativePath(j, file.extension),
                        if (file.extension == "mp4") "video/mp4" else "video/mp2t")
                    opened = o
                    var copied = 0L
                    o.stream.use { out -> file.inputStream().use { input ->
                        val buffer = ByteArray(1 shl 20)
                        while (true) {
                            if (!deliveryPending(j.id)) throw IOException("Delivery cancelled")
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            copied += n
                        }
                    } }
                    if (copied != expected || expected <= 0) throw IOException("The staged recording changed during delivery.")
                    verifyDelivery(o, expected)
                    synchronized(lock) {
                        if (!deliveryPending(j.id)) return@synchronized
                        val status = j.captureStatus ?: JobStatus.COMPLETED
                        val message = j.captureMessage
                        committingIndex = true
                        mutate { st -> st.copy(jobs = st.jobs.map { if (it.id == j.id) it.copy(status = status, bytes = expected,
                            filePath = o.nasPath ?: o.filePath ?: o.contentUri, message = message) else it },
                            recorded = st.recorded.filter { it.id != j.id } + item(j, expected, status, message).copy(
                                nasPath = o.nasPath, localPath = o.filePath, contentUri = o.contentUri, sourceId = o.sourceId)) }
                        committed = true
                    }
                    if (!committed) return@launch
                    file.delete() // retain the original until the destination and durable index are both committed
                    onFinished?.invoke()
                } catch (e: Exception) {
                    if (deliveryPending(j.id)) runCatching { updateJob(j.id) { it.copy(message = "Waiting for destination; recording kept on the Shield.") } }
                    if (e is CancellationException) throw e
                } finally {
                    // If an index write failed at the commit boundary, keep both files in case the
                    // durable state reached disk before verification failed.
                    if (!committed && !committingIndex) opened?.let { deleteOpened(it) }
                    retrying -= j.id
                    runCatching { onChange?.invoke() }.onFailure { Log.e("RecorderEngine", "Cannot update upload alarm", it) }
                }
            }
        }
    }

    private fun item(job: RecordingJob, bytes: Long, status: JobStatus, message: String?) =
        RecordedItem(job.id, job.title, job.subtitle, job.episodeLabel, job.channelName, job.programmeStart, job.durationSeconds, bytes, status = status, message = message)

    fun stopAll() = active.values.forEach { it.cancel() }

    /** Bytes written so far for an active recording (notification). */
    fun progressBytes(jobId: String) = active[jobId]?.bytes ?: 0L

    companion object {
        private const val UPLOAD_RETRY_MS = 120_000L
        private const val GUIDE_CHECK_MS = 60 * 60_000L
    }
}
