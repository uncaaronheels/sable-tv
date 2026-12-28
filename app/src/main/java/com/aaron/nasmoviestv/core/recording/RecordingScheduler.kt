package com.aaron.nasmoviestv.core.recording

import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Pure scheduling logic (port of RecordingScheduler.swift): padding, series matching, dedupe, conflicts. */
object RecordingScheduler {
    /** Resume interrupted automatic captures in a separate file, preserving the partial. */
    internal fun continuation(job: RecordingJob, now: Instant, part: Int): RecordingJob? {
        if (!job.ruleID.startsWith("sport-") || job.status != JobStatus.RECORDING ||
            job.cancelledByUser || !job.recordEnd.isAfter(now.plusSeconds(15))) return null
        val id = java.util.UUID.randomUUID().toString()
        return job.copy(id = id, title = "Part $part - " + job.title.replace(Regex("^Part [0-9]+ - "), ""),
            recordStart = now, status = JobStatus.SCHEDULED, filePath = null, bytes = null,
            message = "Continuing interrupted game", captureStatus = null, captureMessage = null)
    }

    fun paddedWindow(start: Instant, end: Instant, padding: RecordingPadding): Pair<Instant, Instant> =
        start.minusMillis((padding.before * 1000).toLong()) to end.plusMillis((padding.after * 1000).toLong())

    fun normalizeTitle(s: String): String =
        java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.joinToString(" ")

    fun dedupeKey(p: EpgProgramme): String {
        val t = normalizeTitle(p.title)
        if (p.season != null && p.episode != null) return "$t|s${p.season}e${p.episode}"
        if (p.episode != null) return "$t|e${p.episode}"
        val sub = p.subtitle?.let(::normalizeTitle)
        if (!sub.isNullOrEmpty()) return "$t|sub:$sub"
        return "$t|at:${p.start.epochSecond}"
    }

    fun matches(rule: RecordingRule, p: EpgProgramme): Boolean {
        if (rule.kind != RecordingRule.Kind.SERIES) return false
        if (rule.epgID != null && !rule.epgID.equals(p.channelID, ignoreCase = true)) return false
        if (normalizeTitle(rule.title) != normalizeTitle(p.title)) return false
        if (rule.newOnly && p.previouslyShown && !p.isNew) return false
        return true
    }

    fun expand(
        rules: List<RecordingRule>, existing: List<RecordingJob>, now: Instant, padding: RecordingPadding,
        programmes: (String) -> List<EpgProgramme>,
        channelResolver: (String) -> Pair<String, String?>? = { null },
    ): List<RecordingJob> {
        val created = mutableListOf<RecordingJob>()
        val takenKeys = existing.filter { it.status != JobStatus.FAILED && it.status != JobStatus.CANCELLED }.map { "${it.ruleID}#${it.dedupeKey}" }.toMutableSet()
        val takenSlots = existing.filter { it.status.isActive }.map { "${it.channelKey}@${it.programmeStart.epochSecond}" }.toMutableSet()
        val skippedAirings = existing.filter { it.status == JobStatus.CANCELLED || it.cancelledByUser }
            .map { "${it.ruleID}@${it.programmeStart.epochSecond}" }.toSet()
        val rulesWithJobs = existing.map { it.ruleID }.toSet()
        for (rule in rules) {
            val pad = rule.padding ?: padding
            val resolved = channelResolver(rule.channelKey)
            val url = resolved?.first ?: rule.streamURL
            val ua = resolved?.second ?: rule.userAgent
            when (rule.kind) {
                RecordingRule.Kind.ONCE -> {
                    val p = rule.programme ?: continue
                    if (rule.id in rulesWithJobs) continue
                    if (!(p.stop ?: p.start.plusSeconds(3600)).isAfter(now)) continue
                    val job = RecordingJob.create(rule, url, ua, p, pad)
                    created += job
                    takenSlots += "${job.channelKey}@${job.programmeStart.epochSecond}"
                }
                RecordingRule.Kind.SERIES -> {
                    val epg = rule.epgID?.lowercase() ?: continue
                    for (p in programmes(epg).sortedBy { it.start }) {
                        if (!matches(rule, p)) continue
                        if (!(p.stop ?: p.start.plusSeconds(3600)).isAfter(now)) continue
                        val key = "${rule.id}#${dedupeKey(p)}"
                        val slot = "${rule.channelKey}@${p.start.epochSecond}"
                        if (key in takenKeys || slot in takenSlots || "${rule.id}@${p.start.epochSecond}" in skippedAirings) continue
                        takenKeys += key; takenSlots += slot
                        created += RecordingJob.create(rule, url, ua, p, pad)
                    }
                }
            }
        }
        return created
    }

    /** Back-to-back on one channel: padding must not overlap (would need two streams of the same channel). */
    fun trimBackToBack(jobs: List<RecordingJob>): List<RecordingJob> {
        val out = jobs.toMutableList()
        val order = out.indices.filter { out[it].status.isActive }.sortedBy { out[it].programmeStart }
        val last = HashMap<String, Int>()
        for (i in order) {
            val j = last[out[i].channelKey]
            if (j != null && out[i].status == JobStatus.SCHEDULED && !out[j].programmeEnd.isAfter(out[i].programmeStart) && out[j].recordEnd.isAfter(out[i].recordStart)) {
                val boundary = out[i].programmeStart
                val newEnd = minOf(out[j].recordEnd, boundary)
                out[j] = out[j].copy(recordEnd = newEnd)
                out[i] = out[i].copy(recordStart = maxOf(out[i].recordStart, newEnd))
            }
            last[out[i].channelKey] = i
        }
        return out
    }

    /** Sweep line: periods where more than maxStreams active recordings overlap. */
    fun conflicts(jobs: List<RecordingJob>, maxStreams: Int): List<RecordingConflict> {
        data class Ev(val t: Instant, val d: Int, val id: String)
        val events = jobs.filter { it.status.isActive }.flatMap { listOf(Ev(it.recordStart, 1, it.id), Ev(it.recordEnd, -1, it.id)) }
            .sortedWith(compareBy<Ev> { it.t }.thenBy { it.d })
        val running = mutableListOf<String>()
        val result = mutableListOf<RecordingConflict>()
        var curStart: Instant? = null
        val curIds = mutableListOf<String>()
        for (e in events) {
            if (e.d > 0) running += e.id else running.remove(e.id)
            if (running.size > maxOf(1, maxStreams)) {
                if (curStart == null) { curStart = e.t; curIds.clear() }
                for (r in running) if (r !in curIds) curIds += r
            } else if (curStart != null) {
                result += RecordingConflict(curStart, e.t, curIds.toList())
                curStart = null
            }
        }
        return result
    }

    fun conflictsIfAdded(candidate: RecordingJob, jobs: List<RecordingJob>, maxStreams: Int): List<RecordingJob> {
        val ids = conflicts(jobs + candidate, maxStreams).filter { candidate.id in it.jobIDs }.flatMap { it.jobIDs }.toSet()
        return jobs.filter { it.id in ids }
    }

    fun flagConflicts(jobs: List<RecordingJob>, maxStreams: Int): List<RecordingJob> {
        val ids = conflicts(jobs, maxStreams).flatMap { it.jobIDs }.toSet()
        return jobs.map { it.copy(isConflict = it.id in ids && it.status.isActive) }
    }

    data class Actions(val start: List<String>, val stop: List<String>, val skip: List<String>)

    fun actions(jobs: List<RecordingJob>, rules: List<RecordingRule>, now: Instant, maxStreams: Int): Actions {
        val recording = jobs.filter { it.status == JobStatus.RECORDING }
        val stop = recording.filter { !it.recordEnd.isAfter(now) }.map { it.id }
        val stillRunning = recording.size - stop.size
        val due = jobs.filter { it.status == JobStatus.SCHEDULED && !it.recordStart.isAfter(now) && it.recordEnd.isAfter(now) }
        val missed = jobs.filter { it.status == JobStatus.SCHEDULED && !it.recordEnd.isAfter(now) }.map { it.id }
        val order = rules.associate { it.id to ((if (it.kind == RecordingRule.Kind.ONCE) 0 else 1) to it.createdAt) }
        val ranked = due.sortedWith { a, b ->
            val ra = order[a.ruleID] ?: (2 to Instant.MAX); val rb = order[b.ruleID] ?: (2 to Instant.MAX)
            when {
                ra.first != rb.first -> ra.first - rb.first
                ra.second != rb.second -> ra.second.compareTo(rb.second)
                else -> a.recordStart.compareTo(b.recordStart)
            }
        }
        val slots = maxOf(0, maxOf(1, maxStreams) - stillRunning)
        return Actions(ranked.take(slots).map { it.id }, stop, missed)
    }

    /** Next instant something needs to happen (for the exact alarm). */
    fun nextWakeup(jobs: List<RecordingJob>, now: Instant): Instant? =
        jobs.filter { it.status == JobStatus.SCHEDULED && it.recordStart.isAfter(now) }.minOfOrNull { it.recordStart }

    /** Recorder maintenance has its own wakeups even when no programme is currently scheduled. */
    fun nextServiceWakeup(jobs: List<RecordingJob>, now: Instant, guideCheckAt: Instant?, uploadRetryAt: Instant?): Instant? =
        listOfNotNull(nextWakeup(jobs, now)?.minusSeconds(60), guideCheckAt, uploadRetryAt)
            .minOrNull()?.let { maxOf(it, now.plusSeconds(1)) }
}

/** "Evening News/Evening News - S03E12 - Storm Watch.ts" (RecordingFileNamer.swift). */
object RecordingFileNamer {
    fun sanitize(s: String, maxLength: Int = 100): String {
        var out = s.map { if (it in "/\\:*?\"<>|" || it.isISOControl()) ' ' else it }.joinToString("")
        out = out.split(' ').filter { it.isNotEmpty() }.joinToString(" ").trim('.', ' ')
        if (out.length > maxLength) out = out.take(maxLength).trim()
        return out.ifEmpty { "Recording" }
    }

    fun relativePath(job: RecordingJob, ext: String, zone: ZoneId = ZoneId.systemDefault()): String {
        val show = sanitize(job.title)
        var name = show
        if (job.season != null && job.episode != null) {
            name += " - S%02dE%02d".format(job.season, job.episode)
        } else {
            name += " - " + DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm").withZone(zone).format(job.programmeStart)
        }
        if (!job.subtitle.isNullOrEmpty()) name += " - " + sanitize(job.subtitle, 60)
        return "$show/$name.$ext"
    }
}
