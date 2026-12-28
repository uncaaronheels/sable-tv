package com.aaron.nasmoviestv.core.realdebrid

import com.aaron.nasmoviestv.core.TitleCleaner
import com.aaron.nasmoviestv.core.VideoFiles
import com.aaron.nasmoviestv.core.stremio.TorrentHash
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import java.io.IOException

class RdResolveException(message: String) : IOException(message)

data class RdResolved(val torrentId: String, val link: String, val reused: Boolean, val unrestricted: RdUnrestricted)

/** infoHash → Real-Debrid torrent → selected file → unrestricted link. Port of RDTorrentResolver.swift. */
class RdTorrentResolver(
    private val client: RealDebridClient,
    private val pollMs: Long = 1500,
    private val conversionTimeoutMs: Long = 30_000,
    private val downloadTimeoutMs: Long = 15_000,
    private val unrestrictTimeoutMs: Long = 20_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    companion object {
        val errorStatuses = setOf("magnet_error", "error", "virus", "dead")

        /** Prefer the add-on's file index, then match the episode or pick the largest movie file. */
        fun chooseFile(files: List<RdTorrentInfo.File>, fileIdx: Int?, season: Int?, episode: Int?): RdTorrentInfo.File? {
            var videos = files.filter { VideoFiles.isVideo(it.name) }
            val nonSamples = videos.filter { !it.name.lowercase().contains("sample") }
            if (nonSamples.isNotEmpty()) videos = nonSamples
            if (fileIdx != null) videos.firstOrNull { it.id == fileIdx + 1 }?.let { return it }
            if (season != null && episode != null) {
                val requestedEpisode = season to episode
                return videos.firstOrNull { episodeNumber(it.name) == requestedEpisode }
                    ?: videos.singleOrNull()?.takeIf { episodeNumber(it.name) == null }
            }
            return videos.maxByOrNull { it.bytes }
        }

        private fun episodeNumber(name: String): Pair<Int, Int>? {
            val leadingToken = VideoFiles.baseName(name).takeWhile { it != '.' && it != '_' && !it.isWhitespace() }
            val marker = TitleCleaner.clean(name).episode ?: TitleCleaner.episodeMarker(leadingToken)
            return TitleCleaner.seasonEpisode(marker)
        }

        fun stageText(stage: String) = stage
    }

    suspend fun resolve(rawHash: String, fileIdx: Int?, season: Int?, episode: Int?, progress: (String) -> Unit = {}): RdResolved {
        val hash = rawHash.trim().lowercase()
        if (!TorrentHash.isValid(hash)) throw RdResolveException("That source has no valid torrent hash.")
        val code = if (season != null && episode != null) "S%02dE%02d".format(season, episode) else null
        progress("Checking your Real-Debrid torrents…")
        var torrentId: String? = null
        var reused = false
        val existing = client.torrents(100).firstOrNull { it.hash?.lowercase() == hash && it.status !in errorStatuses }
        if (existing != null) {
            val info = client.torrentInfo(existing.id)
            when {
                info.status == "downloaded" -> {
                    val link = playableLink(info, fileIdx, season, episode)
                    if (link != null) {
                        progress("Already on Real-Debrid, getting the link…")
                        return RdResolved(info.id, link, true, unrestrictLink(link))
                    }
                }
                info.status == "waiting_files_selection" || info.status == "magnet_conversion" -> { torrentId = info.id; reused = true }
                else -> throw RdResolveException("Not cached on Real-Debrid. It's ${if (info.status == "queued") "queued" else "downloading (${info.progress.toInt()}%)"} on your account — pick a cached source, or try again later when it's ready.")
            }
        }
        if (torrentId == null) { progress("Sending to Real-Debrid…"); torrentId = client.addMagnet(hash) }
        val id = torrentId

        var info = client.torrentInfo(id)
        val convertDeadline = clock() + conversionTimeoutMs
        while (info.status == "magnet_conversion" || (info.status == "queued" && info.files.isEmpty())) {
            if (info.status in errorStatuses) throw RdResolveException("Real-Debrid couldn't process that torrent (${info.status.replace('_', ' ')}).")
            if (clock() > convertDeadline) throw RdResolveException("Real-Debrid took too long to read that torrent. Try again or pick another source.")
            progress("Real-Debrid is reading the torrent…")
            delay(pollMs)
            info = client.torrentInfo(id)
        }
        if (info.status in errorStatuses) throw RdResolveException("Real-Debrid couldn't process that torrent (${info.status.replace('_', ' ')}).")

        var wantedId: Int? = null
        if (info.status == "waiting_files_selection") {
            val file = chooseFile(info.files, fileIdx, season, episode)
                ?: throw RdResolveException(if (code != null) "Couldn't find $code in that torrent. Try another source." else "That torrent has no playable video file.")
            progress("Selecting ${file.name}…")
            client.selectFiles(id, listOf(file.id))
            wantedId = file.id
            info = client.torrentInfo(id)
        }

        val downloadDeadline = clock() + downloadTimeoutMs
        while (info.status != "downloaded") {
            if (info.status in errorStatuses) throw RdResolveException("Real-Debrid couldn't process that torrent (${info.status.replace('_', ' ')}).")
            if (clock() > downloadDeadline) throw RdResolveException("Not cached on Real-Debrid. It's now ${if (info.status == "queued") "queued" else "downloading (${info.progress.toInt()}%)"} on your account. Pick a cached source, or try again later when it's ready.")
            progress(if (info.status == "queued") "Queued on Real-Debrid…" else "Real-Debrid: ${info.status.replace('_', ' ')} ${info.progress.toInt()}%…")
            delay(pollMs)
            info = client.torrentInfo(id)
        }
        val link = playableLink(info, fileIdx, season, episode, wantedId)
            ?: throw RdResolveException(if (code != null) "Couldn't find $code in that torrent." else "That torrent has no playable video file.")
        progress("Getting the playable link…")
        return RdResolved(id, link, reused, unrestrictLink(link))
    }

    private fun playableLink(info: RdTorrentInfo, fileIdx: Int?, season: Int?, episode: Int?, selectedId: Int? = null): String? {
        val playable = info.playableFiles
        // Resolve an indexed file or episode from the full pack, since only some files may be downloaded.
        val candidates = if (fileIdx != null || (season != null && episode != null)) info.files else playable.map { it.first }
        val wantedId = selectedId ?: chooseFile(candidates, fileIdx, season, episode)?.id ?: return null
        return playable.firstOrNull { it.first.id == wantedId }?.second
    }

    private suspend fun unrestrictLink(link: String): RdUnrestricted {
        return try {
            withTimeout(unrestrictTimeoutMs) { client.unrestrict(link) }
        } catch (e: TimeoutCancellationException) {
            throw RdResolveException("Real-Debrid took too long to open that file. Try again or pick another source.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: RdResolveException) {
            throw e
        } catch (e: Exception) {
            throw RdResolveException(e.message ?: "Couldn't get a playable link. Pick another source.")
        }
    }
}
