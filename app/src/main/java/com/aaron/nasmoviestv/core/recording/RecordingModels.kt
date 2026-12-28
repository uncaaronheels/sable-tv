package com.aaron.nasmoviestv.core.recording

import com.aaron.nasmoviestv.core.IsoInstant
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

// JSON field names and enum raw values match the iOS/Mac recorder (RecordingModels.swift) so the iPhone app can
// talk to the Shield's recorder API unchanged. Durations are seconds (Double), dates ISO-8601.

@Serializable
data class RecordingPadding(val before: Double = 120.0, val after: Double = 300.0) {
    val summary get() = "${(before / 60).toInt()} min early · ${(after / 60).toInt()} min late"
}

/** Recorder preferences. iOS fields + Shield-only extras (ignored by the iPhone). */
@Serializable
data class RecorderSettings(
    val padding: RecordingPadding = RecordingPadding(),
    val maxSimultaneousStreams: Int = 2,
    /** NAS folder (on the NAS share) where recordings are saved. */
    val nasFolder: String = "/Recordings",
    val mountedFolderPath: String? = null,
    val folderIsOnNAS: Boolean = true,
    // --- Shield extras ---
    /** Default destination for recordings when "Remember my choice" was ticked (null = ask every time). */
    val defaultDestination: SavedDestination? = null,
    /** Destination used for recordings scheduled from the iPhone (no dialog possible there). */
    val apiDestination: SavedDestination? = null,
)

/** Where a recording/download is written. */
@Serializable
data class SavedDestination(
    val kind: Kind,
    /** SAF tree URI of a folder on the Shield's USB drive (kind = SHIELD_DRIVE, picked with the system folder picker). */
    val treeUri: String? = null,
    /** Or a direct folder path on the drive (the app's own folder, e.g. /storage/1234-ABCD/Android/media/<app>/Recordings). */
    val filePath: String? = null,
    /** SMB source id + folder (kind = NAS). */
    val sourceId: String? = null,
    val folder: String? = null,
    val label: String = "",
) {
    @Serializable
    enum class Kind { @SerialName("shieldDrive") SHIELD_DRIVE, @SerialName("nas") NAS }
}

@Serializable
data class RecordingRule(
    val id: String = UUID.randomUUID().toString(),
    val kind: Kind,
    val channelKey: String,
    val channelName: String,
    val epgID: String? = null,
    val streamURL: String,
    val userAgent: String? = null,
    val title: String,
    val newOnly: Boolean = true,
    val programme: EpgProgramme? = null,
    val padding: RecordingPadding? = null,
    val createdAt: IsoInstant = Instant.now(),
    /** Shield extra: where this rule's recordings go (null = recorder default). */
    val destination: SavedDestination? = null,
    val gameFeeds: List<String> = emptyList(),
    val matchup: String? = null,
) {
    @Serializable
    enum class Kind { @SerialName("once") ONCE, @SerialName("series") SERIES }

    companion object {
        fun once(p: EpgProgramme, ch: LiveChannel, epgID: String?, dest: SavedDestination? = null) = RecordingRule(
            kind = Kind.ONCE, channelKey = ch.key, channelName = ch.name, epgID = epgID ?: p.channelID,
            streamURL = ch.streamURL, userAgent = ch.userAgent, title = p.title, programme = p, destination = dest,
        )

        fun series(p: EpgProgramme, ch: LiveChannel, epgID: String?, newOnly: Boolean = true, dest: SavedDestination? = null) = RecordingRule(
            kind = Kind.SERIES, channelKey = ch.key, channelName = ch.name, epgID = epgID ?: p.channelID,
            streamURL = ch.streamURL, userAgent = ch.userAgent, title = p.title, newOnly = newOnly, destination = dest,
        )
    }
}

@Serializable
enum class JobStatus {
    @SerialName("scheduled") SCHEDULED, @SerialName("recording") RECORDING, @SerialName("uploading") UPLOADING,
    @SerialName("completed") COMPLETED, @SerialName("failed") FAILED, @SerialName("cancelled") CANCELLED;
    val isActive get() = this == SCHEDULED || this == RECORDING
}

@Serializable
data class RecordingJob(
    val id: String = UUID.randomUUID().toString(),
    val ruleID: String,
    val channelKey: String,
    val channelName: String,
    val streamURL: String,
    val userAgent: String? = null,
    val title: String,
    val subtitle: String? = null,
    val desc: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeLabel: String? = null,
    val programmeStart: IsoInstant,
    val programmeEnd: IsoInstant,
    val recordStart: IsoInstant,
    val recordEnd: IsoInstant,
    val status: JobStatus = JobStatus.SCHEDULED,
    val isConflict: Boolean = false,
    val filePath: String? = null,
    val bytes: Long? = null,
    val message: String? = null,
    val dedupeKey: String,
    /** Shield extra. */
    val destination: SavedDestination? = null,
    /** Preserve an explicit stop request across an interrupted recording or delivery. */
    val cancelledByUser: Boolean = false,
    /** The capture result while a staged file is still waiting for delivery. */
    val captureStatus: JobStatus? = null,
    val captureMessage: String? = null,
    val problemDismissed: Boolean = false,
) {
    val durationSeconds: Double get() = (programmeEnd.epochSecond - programmeStart.epochSecond).toDouble()

    companion object {
        fun create(rule: RecordingRule, url: String, ua: String?, p: EpgProgramme, padding: RecordingPadding): RecordingJob {
            val end = p.stop ?: p.start.plusSeconds(3600)
            val (rs, re) = RecordingScheduler.paddedWindow(p.start, end, padding)
            return RecordingJob(
                ruleID = rule.id, channelKey = rule.channelKey, channelName = rule.channelName, streamURL = url, userAgent = ua,
                title = p.title, subtitle = p.subtitle, desc = p.desc, season = p.season, episode = p.episode, episodeLabel = p.episodeLabel,
                programmeStart = p.start, programmeEnd = end, recordStart = rs, recordEnd = re,
                dedupeKey = RecordingScheduler.dedupeKey(p), destination = rule.destination,
            )
        }
    }
}

@Serializable
data class RecordingConflict(val start: IsoInstant, val end: IsoInstant, val jobIDs: List<String>)

@Serializable
data class RecordedItem(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val episodeLabel: String? = null,
    val channelName: String,
    val recordedAt: IsoInstant,
    val duration: Double,
    val bytes: Long,
    val nasPath: String? = null,
    val localPath: String? = null,
    val status: JobStatus,
    val message: String? = null,
    /** Shield extra: content:// URI on the Shield drive, or smb source id for nasPath. */
    val contentUri: String? = null,
    val sourceId: String? = null,
)
