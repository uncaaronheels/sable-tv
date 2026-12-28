package com.aaron.nasmoviestv.repo

import android.content.Context
import android.util.Xml
import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.livetv.ChannelArtwork
import com.aaron.nasmoviestv.core.livetv.ChannelMapper
import com.aaron.nasmoviestv.core.livetv.EpgChannel
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.HttpFetcher
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.livetv.M3UParser
import com.aaron.nasmoviestv.core.livetv.PlaylistSecrets
import com.aaron.nasmoviestv.core.livetv.PlaylistSource
import com.aaron.nasmoviestv.core.livetv.ResolvedPlaylist
import com.aaron.nasmoviestv.core.livetv.StableHash
import com.aaron.nasmoviestv.core.livetv.XmlTvParser
import com.aaron.nasmoviestv.core.recording.FeedPolicy
import com.aaron.nasmoviestv.core.recording.RecordingJob
import com.aaron.nasmoviestv.core.livetv.XtreamAccount
import com.aaron.nasmoviestv.core.livetv.XtreamClient
import com.aaron.nasmoviestv.core.livetv.XtreamPortals
import com.aaron.nasmoviestv.data.SecureStore
import com.aaron.nasmoviestv.data.SettingsStore
import com.aaron.nasmoviestv.data.db.AppDatabase
import com.aaron.nasmoviestv.data.db.ChannelEntity
import com.aaron.nasmoviestv.data.db.EpgChannelEntity
import com.aaron.nasmoviestv.data.db.FavoriteEntity
import com.aaron.nasmoviestv.data.db.KvEntity
import com.aaron.nasmoviestv.data.db.ProgrammeEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.util.UUID

data class GuideStatus(val busy: Boolean = false, val message: String? = null, val error: String? = null, val lastRefresh: Instant? = null)

data class Category(val id: String, val name: String, val count: Int) {
    companion object { const val FAVORITES = "★fav"; const val ALL = "★all" }
}

/** Playlists (Xtream primary, M3U), merged XMLTV guides, favorites and guide queries. Port of LiveTVModel/GuideRefresher. */
class LiveTvRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val secure: SecureStore,
    private val http: HttpFetcher,
    private val scope: CoroutineScope,
) {
    val status = MutableStateFlow(GuideStatus())
    val channels: StateFlow<List<LiveChannel>> = db.guide().channelsFlow().map { l -> l.map { it.toModel() } }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())
    val favorites: StateFlow<List<String>> = db.guide().favoritesFlow().map { l -> l.map { it.channelKey } }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    private val epgIds = HashMap<String, String?>()
    private val mutex = Mutex()
    var onGuideRefreshed: (() -> Unit)? = null

    init {
        scope.launch(Dispatchers.IO) {
            // A completed refresh already persisted the finalized mappings. Let the cached
            // lineup render without repeating a full matching pass at every cold launch.
            val cachedRefresh = lastRefresh()
            status.compareAndSet(GuideStatus(), GuideStatus(lastRefresh = cachedRefresh))
        }
    }

    private val playlistDir = File(context.filesDir, "playlists").apply { mkdirs() }
    fun playlistFile(id: String): File {
        val file = File(playlistDir, "$id.m3u").canonicalFile
        require(id.isNotBlank() && file.parentFile == playlistDir.canonicalFile) { "Invalid playlist identifier." }
        return file
    }

    // ---- Playlist management -------------------------------------------------------------------

    init {
        rememberPortals()
    }

    /** Legacy TLS exceptions are explicit per playlist. Disabling or deleting one revokes its exception. */
    private fun rememberPortals() {
        val urls = settings.value.playlists.filter { it.enabled && it.allowInsecureConnection }.mapNotNull { p ->
            p.xtreamServer ?: secrets(p.id).m3uURL
        }
        XtreamPortals.replaceFromUrls(urls)
    }

        fun secrets(id: String): PlaylistSecrets = secure.get(SecureStore.playlist(id))?.let { runCatching { AppJson.decodeFromString(PlaylistSecrets.serializer(), it) }.getOrNull() } ?: PlaylistSecrets()
    fun setSecrets(id: String, s: PlaylistSecrets?) = secure.set(SecureStore.playlist(id), s?.let { AppJson.encodeToString(PlaylistSecrets.serializer(), it) })

    /** VOD only needs Xtream credentials, never the in-memory contents of local M3U files. */
    fun resolvedXtream(): List<ResolvedPlaylist> = settings.value.playlists
        .filter { it.enabled && it.kind == PlaylistSource.Kind.XTREAM }
        .map { ResolvedPlaylist(it, secrets(it.id), null) }

    fun resolved(): List<ResolvedPlaylist> = settings.value.playlists.map { p ->
        ResolvedPlaylist(p, secrets(p.id), if (p.kind == PlaylistSource.Kind.M3U_FILE) playlistFile(p.id).takeIf { it.exists() }?.readText() else null)
    }

    fun savePlaylist(source: PlaylistSource, secrets: PlaylistSecrets, fileContents: String? = null) {
        val file = playlistFile(source.id)
        setSecrets(source.id, secrets)
        fileContents?.let { file.writeText(it) }
        settings.update { s -> s.copy(playlists = s.playlists.filter { it.id != source.id } + source, onboardingComplete = true) }
        rememberPortals()
        refresh(force = true)
    }

    fun removePlaylist(id: String) {
        setSecrets(id, null); playlistFile(id).delete()
        settings.update { s -> s.copy(playlists = s.playlists.filter { it.id != id }) }
        rememberPortals()
        scope.launch { db.guide().deleteChannels(id); refresh(force = true) }
    }

    /** Playlists sent from the iPhone through the recorder API ("Send playlists to the recorder"). */
    fun importFromPhone(list: List<ResolvedPlaylist>) {
        list.forEach { playlistFile(it.source.id) }
        for (r in list) {
            setSecrets(r.source.id, r.secrets)
            r.fileContents?.let { playlistFile(r.source.id).writeText(it) }
        }
        settings.update { s -> s.copy(playlists = s.playlists.filter { p -> list.none { it.source.id == p.id } } + list.map { it.source }) }
        rememberPortals()
        refresh(force = true)
    }

    fun guideUrl(id: String) = secure.get(SecureStore.guideUrl(id))
    fun saveGuideSource(name: String, url: String, id: String = UUID.randomUUID().toString()) {
        val existing = settings.value.guideSources.firstOrNull { guideUrl(it.id) == url.trim() }
        if (existing != null) {
            settings.update { s -> s.copy(guideSources = s.guideSources.map { if (it.id == existing.id) it.copy(enabled = true) else it }) }
            refresh(force = true); return
        }
        secure.set(SecureStore.guideUrl(id), url.trim())
        settings.update { s -> s.copy(guideSources = s.guideSources.filter { it.id != id } + com.aaron.nasmoviestv.core.livetv.GuideSource(id, name.ifBlank { "Guide" })) }
        refresh(force = true)
    }
    /** Explicit bulk repair action: keep custom guides and enable the recommended US feeds in one refresh. */
    fun addRecommendedUsGuides() {
        val byUrl = settings.value.guideSources.associateBy { guideUrl(it.id) }
        val sources = com.aaron.nasmoviestv.core.livetv.GuideCatalog.feeds.take(2).map { (name, url) ->
            byUrl[url]?.copy(enabled = true) ?: com.aaron.nasmoviestv.core.livetv.GuideSource(
                UUID.randomUUID().toString(), name
            ).also { secure.set(SecureStore.guideUrl(it.id), url) }
        }
        val ids = sources.mapTo(HashSet()) { it.id }
        settings.update { old -> old.copy(guideSources = old.guideSources.filterNot { it.id in ids } + sources) }
        refresh(force = true)
    }

    fun applySmartGuideMatching() = scope.launch(Dispatchers.IO) {
        mutex.withLock { remap() }
        status.value = status.value.copy(lastRefresh = Instant.now())
        onGuideRefreshed?.invoke()
    }
    fun toggleGuideSource(id: String) {
        settings.update { s -> s.copy(guideSources = s.guideSources.map { if (it.id == id) it.copy(enabled = !it.enabled) else it }) }
        refresh(force = true)
    }
    fun removeGuideSource(id: String) {
        secure.set(SecureStore.guideUrl(id), null)
        settings.update { s -> s.copy(guideSources = s.guideSources.filter { it.id != id }) }
        refresh(force = true)
    }

    /** Signs in (trying http/https/ports). Returns the summary and the server address that worked. */
    suspend fun testXtream(server: String, user: String, pass: String, userAgent: String? = null, allowInsecureConnection: Boolean = false): Pair<String, String> {
        val c = XtreamClient(XtreamAccount(server, user.trim(), pass.trim(), allowInsecureConnection), http.withUserAgent(userAgent))
        val auth = c.authenticate()
        val count = try { c.channels("test").size } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        return auth.summary(count) to c.account.baseURL
    }

    // ---- Refresh ---------------------------------------------------------------------------------

    private fun lastRefresh(): Instant? = runCatching { db.library().kv("guide.lastRefresh")?.toLongOrNull()?.let { Instant.ofEpochSecond(it) } }.getOrNull()

    fun refreshIfStale() = scope.launch(Dispatchers.IO) { refreshIfNeeded() }

    /** Also called from the DVR service while the activity is closed. One refresh may run at a time. */
    suspend fun refreshIfNeeded(): Boolean = withContext(Dispatchers.IO) {
        if (settings.value.playlists.isEmpty() && settings.value.guideSources.isEmpty() || !mutex.tryLock()) return@withContext false
        try {
            val now = Instant.now().epochSecond
            val retryAt = db.library().kv("guide.retryAt")?.toLongOrNull() ?: 0L
            val last = status.value.lastRefresh ?: lastRefresh()
            val due = if (retryAt > 0) now >= retryAt else last == null || now - last.epochSecond >= settings.value.guideRefreshHours.coerceAtLeast(1) * 3600L
            if (due) refreshLocked()
            due
        } finally { mutex.unlock() }
    }

    fun refresh(force: Boolean = false) = scope.launch(Dispatchers.IO) { if (force || !mutex.isLocked) refreshNow() }

    suspend fun refreshNow() = mutex.withLock { refreshLocked() }

    private suspend fun refreshLocked() {
        val errors = mutableListOf<String>()
        try {
            rememberPortals()
            status.value = status.value.copy(busy = true, message = "Loading channels…", error = null)
            val playlists = resolved().filter { it.source.enabled }
            val epgUrls = LinkedHashMap<String, String?>() // url → user agent
            var playlistRefreshFailed = false
            for (r in playlists) {
                try {
                    val (chs, headerEpg) = loadChannels(r)
                    check(chs.isNotEmpty()) { "The provider returned no valid channels. The previous lineup was retained." }
                    db.guide().replaceChannels(r.source.id, chs.map { ChannelEntity.from(it) })
                    if (r.source.kind == PlaylistSource.Kind.XTREAM || r.source.useHeaderEPG) headerEpg.forEach { epgUrls.putIfAbsent(it, r.source.userAgent) }
                    r.secrets.epgURLs.forEach { epgUrls.putIfAbsent(it, r.source.userAgent) }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { playlistRefreshFailed = true; errors += "${r.source.name}: ${e.message}" }
            }
            db.guide().deleteChannelsExcept(playlists.map { it.source.id }.ifEmpty { listOf("-") })
            val providerUrls = epgUrls.keys.toSet()
            for (g in settings.value.guideSources.filter { it.enabled }) guideUrl(g.id)?.let { epgUrls.putIfAbsent(it, null) }

            val keep = HashSet<String>()
            var n = 0
            for ((url, ua) in epgUrls) {
                n++
                val source = StableHash.fnv1a(url)
                keep += source
                status.value = status.value.copy(message = "Loading TV guide $n of ${epgUrls.size}…")
                db.library().setKv(KvEntity("guide.priority.$source", if (url in providerUrls) "0" else "1"))
                val guideName = settings.value.guideSources.firstOrNull { guideUrl(it.id) == url }?.name ?: "Provider guide"
                db.library().setKv(KvEntity("guide.name.$source", guideName))
                if (com.aaron.nasmoviestv.core.livetv.GuideCatalog.publicFeed(url)) {
                    val key = "guide.attempt.$source"
                    val stamp = Instant.now().epochSecond
                    val last = db.library().kv(key)?.toLongOrNull()
                    if (last != null && stamp - last < 12 * 3600) continue
                    val failed = db.library().kv("guide.failed.$source")?.toLongOrNull()
                    if (failed != null && stamp - failed < 30 * 60) continue
                }
                try {
                    importEpg(url, ua, source)
                    if (com.aaron.nasmoviestv.core.livetv.GuideCatalog.publicFeed(url))
                        db.library().setKv(KvEntity("guide.attempt.$source", "${Instant.now().epochSecond}"))
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    if (com.aaron.nasmoviestv.core.livetv.GuideCatalog.publicFeed(url))
                        db.library().setKv(KvEntity("guide.failed.$source", "${Instant.now().epochSecond}"))
                    errors += "Guide $n: download or import failed (cached guide retained)"
                }
            }
            // If a playlist failed, its header guide URLs are unknown; preserve last successful data.
            if (!playlistRefreshFailed) for (s in db.guide().epgSources()) if (s !in keep && s != SHORT_EPG) { db.guide().deleteProgrammes(s); db.guide().deleteEpgChannels(s) }
            val now = Instant.now().epochSecond
            db.guide().prune(now - 3 * 3600, now + 14 * 24 * 3600)
            remap()
            val complete = errors.isEmpty()
            if (complete) db.library().setKv(KvEntity("guide.lastRefresh", "$now"))
            db.library().setKv(KvEntity("guide.retryAt", if (complete) "0" else "${now + 300}"))
            status.value = GuideStatus(false, null, errors.joinToString("\n").ifEmpty { null }, if (complete) Instant.ofEpochSecond(now) else status.value.lastRefresh ?: lastRefresh())
            onGuideRefreshed?.invoke()
        } catch (e: kotlinx.coroutines.CancellationException) {
            status.value = status.value.copy(busy = false, message = null)
            throw e
        } catch (e: Exception) {
            runCatching { db.library().setKv(KvEntity("guide.retryAt", "${Instant.now().epochSecond + 300}")) }
            status.value = status.value.copy(busy = false, message = null, error = e.message)
        }
    }

    private suspend fun loadChannels(r: ResolvedPlaylist): Pair<List<LiveChannel>, List<String>> {
        r.xtreamAccount?.let { account ->
            val lineup = XtreamClient(account, http.withUserAgent(r.source.userAgent)).lineup(r.source.id)
            return lineup.channels to lineup.epgURLs
        }
        val text = when (r.source.kind) {
            PlaylistSource.Kind.M3U_URL -> http.text(r.secrets.m3uURL ?: error("No playlist link"), r.source.userAgent)
            PlaylistSource.Kind.M3U_FILE -> r.fileContents ?: error("Playlist file missing")
            PlaylistSource.Kind.XTREAM -> error("Xtream login incomplete")
        }
        val pl = M3UParser.parse(text, r.source.id)
        return pl.channels to pl.epgURLs
    }

    /** Streams one XMLTV file into a staging source, then swaps it in (the old guide stays visible meanwhile). */
    private suspend fun importEpg(url: String, ua: String?, source: String) = withContext(Dispatchers.IO) {
        val staging = "$source~staging"
        db.guide().deleteProgrammes(staging); db.guide().deleteEpgChannels(staging)
        val now = Instant.now()
        val parser = XmlTvParser({ Xml.newPullParser() }, keepFrom = now.minusSeconds(3600), keepUntil = now.plusSeconds(14 * 24 * 3600))
        val progBuf = ArrayList<ProgrammeEntity>(2000)
        val chBuf = ArrayList<EpgChannelEntity>(500)
        fun flush() {
            if (progBuf.isEmpty() && chBuf.isEmpty()) return
            db.runInTransaction {
                if (chBuf.isNotEmpty()) db.guide().insertEpgChannelsBlocking(chBuf.toList())
                if (progBuf.isNotEmpty()) db.guide().insertProgrammesBlocking(progBuf.toList())
            }
            progBuf.clear(); chBuf.clear()
        }
        val (stream, close) = http.open(url, ua)
        try {
            parser.parse(stream, { ch ->
                chBuf += EpgChannelEntity(staging, ch.id, ch.displayNames.joinToString("\u001f"), ChannelArtwork.resolve(ch.icon, url))
                if (chBuf.size >= 500) flush()
            }, { p ->
                progBuf += ProgrammeEntity.from(staging, p)
                if (progBuf.size >= 2000) flush()
            })
            flush()
        } catch (e: Exception) {
            db.guide().deleteProgrammes(staging); db.guide().deleteEpgChannels(staging)
            throw e
        } finally { close() }
        if (parser.programmeCount == 0) {
            db.guide().deleteProgrammes(staging); db.guide().deleteEpgChannels(staging)
            throw IllegalStateException("The guide was empty.")
        }
        db.guide().fillMissingStops(staging)
        db.guide().swapIn(staging, source)
    }

    /** channels.epgId = matched XMLTV id (tvg-id, then normalised names) across ALL merged guides. */
    private suspend fun remap() {
        val indexes = linkedMapOf<String, ChannelMapper.EpgIndex>()
        for (e in db.guide().epgChannels().filterNot { it.source.endsWith("~staging") || it.source == SHORT_EPG }) {
            indexes.getOrPut(e.source) { ChannelMapper.EpgIndex() }.add(EpgChannel(e.id, e.names.split('\u001f').filter { it.isNotEmpty() }, e.icon))
        }
        for (source in db.guide().epgSources().filterNot { it.endsWith("~staging") || it == SHORT_EPG }) {
            if (source !in indexes) {
                val index = ChannelMapper.EpgIndex()
                for (id in db.guide().programmeChannelsForSource(source)) index.add(EpgChannel(id, emptyList(), null))
                indexes[source] = index
            }
        }
        val ordered = indexes.entries.sortedWith(compareBy({ priority(it.key) }, { it.key }))
        val all = db.guide().channels()
        val preferences = settings.value
        val overrides = preferences.epgOverrides
        val primaryUpdates = mutableMapOf<String, String?>()
        val mappings = ArrayList<com.aaron.nasmoviestv.data.db.ChannelEpgEntity>()
        for (c in all) {
            val manual = overrides[c.key]
            val matches = if (manual == "") emptyList() else ordered.mapNotNull { (source, index) ->
                val id = if (manual != null) manual.takeIf { it in index.ids } else ChannelMapper.epgID(c.toModel(), index, preferences.smartGuideMatching)
                id?.let { com.aaron.nasmoviestv.data.db.ChannelEpgEntity(c.key, source, it) }
            }
            mappings.addAll(matches)
            val id = matches.firstOrNull()?.epgId ?: if (manual == "") null else manual ?: c.tvgId?.lowercase() ?: "xt:${c.key}".lowercase()
            if (id != c.epgId) primaryUpdates[c.key] = id
        }
        db.guide().applyGuideMappings(primaryUpdates, mappings)
        synchronized(epgIds) { epgIds.clear() }
    }

    // ---- Queries ---------------------------------------------------------------------------------

    /** Existing mapped guide artwork only: no new feeds, no per-row DB calls, and no program artwork. */
    suspend fun guideLogos(): Map<String, List<String>> = withContext(Dispatchers.IO) {
        val dbGuide = db.guide()
        val icons = dbGuide.guideIcons().mapNotNull { row ->
            ChannelArtwork.resolve(row.icon)?.let { url -> Triple(row.source, row.id, url) }
        }
        if (icons.isEmpty()) return@withContext emptyMap()
        val priorities = icons.map { it.first }.distinct().associateWith(::priority)
        ChannelArtwork.byChannel(
            icons,
            dbGuide.allMappings().map { Triple(it.channelKey, it.source, it.epgId) },
            priorities,
        )
    }

    suspend fun categories(): List<Category> {
        val chans = channels.value
        val favs = favorites.value
        val out = mutableListOf(Category(Category.FAVORITES, "Favorites ★", favs.size), Category(Category.ALL, "All channels", chans.size))
        db.guide().groups().forEach { out += Category(it.grp, it.grp, it.n) }
        return out
    }

    fun channelsIn(categoryId: String): List<LiveChannel> {
        val all = channels.value
        return when (categoryId) {
            Category.FAVORITES -> { val byKey = all.associateBy { it.key }; favorites.value.mapNotNull { byKey[it] } }
            Category.ALL -> all
            else -> all.filter { it.group == categoryId }
        }
    }

    suspend fun epgIdFor(key: String): String? {
        synchronized(epgIds) { if (epgIds.containsKey(key)) return epgIds[key] }
        val id = withContext(Dispatchers.IO) { db.guide().channel(key)?.epgId }
        synchronized(epgIds) { epgIds[key] = id }
        return id
    }

    fun epgIdBlocking(key: String): String? = db.guide().channel(key)?.epgId

    /** A bounded, indexed batch for each viewport, rather than multiple queries per channel. */
    suspend fun programmes(channels: List<LiveChannel>, from: Instant, to: Instant): Map<String, List<EpgProgramme>> =
        withContext(Dispatchers.IO) {
            val overrides = settings.value.epgOverrides
            val result = LinkedHashMap<String, List<EpgProgramme>>()
            channels.distinctBy { it.key }.chunked(48).forEach { chunk ->
                val dao = db.guide()
                val keys = chunk.map { it.key }
                val batch = dao.guideBatchRows(keys, from.epochSecond, to.epochSecond, SHORT_EPG)
                val byKey = batch.groupBy { it.lineupKey }
                val primary = dao.guideBatchChannels(keys).associate { it.key to it.epgId }
                val sources = batch.map { it.programme.source }.distinct()
                val metadata = if (sources.isEmpty()) emptyMap() else db.library().guideMetadata(
                    sources.flatMap { listOf("guide.priority.$it", "guide.name.$it") }).associate { it.key to it.value }
                for (key in keys) {
                    val rows = byKey[key].orEmpty()
                    val hasMapped = rows.any { it.mapped }
                    val usable = if (overrides[key] == "") emptyList() else rows.asSequence()
                        .filter { it.mapped || it.programme.source == SHORT_EPG || !hasMapped && !it.programme.source.endsWith("~staging") }
                        .map { it.programme }.toList()
                    result[key] = mergeGuideRows(usable, primary[key],
                        { metadata["guide.priority.$it"]?.toIntOrNull() ?: if (it == SHORT_EPG) 2 else 0 },
                        { metadata["guide.name.$it"] ?: if (it == SHORT_EPG) "Provider quick guide" else "Guide" })
                }
            }
            result
        }

    private fun priority(source: String): Int = if (source == SHORT_EPG) 2 else db.library().kv("guide.priority.$source")?.toIntOrNull() ?: 0

    /** Called once on the recording IO worker, including after a cold start. */
    fun backupFeeds(job: RecordingJob): List<LiveChannel> {
        val dao = db.guide()
        val main = dao.channel(job.channelKey)?.toModel() ?: return emptyList()
        if (!FeedPolicy.station(main.name, job.channelName)) return emptyList()
        if (settings.value.playlists.none { it.enabled && it.id == main.playlistID }) return emptyList()
        val mid = job.programmeStart.plusSeconds(
            ((job.programmeEnd.epochSecond - job.programmeStart.epochSecond) / 2).coerceAtLeast(0))
        val title = job.title.trim()
        val candidates = dao.channelsBlocking().asSequence()
            .filter { it.playlistId == main.playlistID && it.key != main.key && it.streamUrl != job.streamURL }
            .filter { FeedPolicy.station(main.name, it.name) }
            .map { it.toModel() }
            .filter { it.streamURL.startsWith("http://", true) || it.streamURL.startsWith("https://", true) }
            .distinctBy { it.streamURL }
            .take(20).toList()
        return candidates.mapNotNull { ch ->
            val guides = mergedForChannel(ch.key, mid, mid.plusSeconds(1))
            val same = guides.any { p ->
                title.isNotBlank() && p.title.trim().equals(title, true) &&
                    (job.subtitle.isNullOrBlank() || p.subtitle.isNullOrBlank() || job.subtitle.trim().equals(p.subtitle.trim(), true)) &&
                    (job.episode == null || p.episode == null || job.episode == p.episode) &&
                    (job.season == null || p.season == null || job.season == p.season)
            }
            if (FeedPolicy.allowed(main.tvgID, ch.tvgID, guides.isNotEmpty(), same))
                ch to ((if (same) 10 else 0) + FeedPolicy.quality(ch.name)) else null
        }.sortedByDescending { it.second }.take(5).map { it.first }
    }

    /** Recheck the guide at capture time. Channel lineups can change between booking and kickoff. */
    internal fun gameBackups(job: RecordingJob, rule: com.aaron.nasmoviestv.core.recording.RecordingRule): List<LiveChannel> {
        val league = com.aaron.nasmoviestv.core.sports.SportsLeague.entries.firstOrNull {
            it.name == rule.matchup?.substringBefore(':')
        } ?: return emptyList()
        val at = job.programmeStart
        val directory = com.aaron.nasmoviestv.NASMoviesApp.instance.sports.teams.value
        return rule.gameFeeds.asSequence().filter { it != job.channelKey }.mapNotNull { db.guide().channel(it)?.toModel() }
            .filter { ch -> ch.streamURL.isNotBlank() && settings.value.playlists.any { it.enabled && it.id == ch.playlistID } }
            .filter { ch ->
                mergedForChannel(ch.key, at, at.plusSeconds(1)).any { p ->
                    val game = SportsRepository.guideGame(SportsRepository.Entry(ch, league), p, at, directory)
                    p.start == at && game != null && gameKey(game, directory) == rule.matchup
                }
            }.distinctBy { it.streamURL }.take(5).toList()
    }

    private fun mergedForChannel(key: String, from: Instant, to: Instant): List<EpgProgramme> {
        if (settings.value.epgOverrides[key] == "") return emptyList()
        val primary = db.guide().channel(key)?.epgId
        val rows = db.guide().mappedProgrammes(key, from.epochSecond, to.epochSecond)
        val fallback = db.guide().programmesBlocking(listOfNotNull(primary, "xt:$key".lowercase()), from.epochSecond, to.epochSecond)
        val combined = if (rows.isEmpty()) fallback.filterNot { it.source.endsWith("~staging") } else rows + fallback.filter { it.source == SHORT_EPG }
        return mergeGuideRows(combined, primary, ::priority) { source ->
            db.library().kv("guide.name.$source") ?: if (source == SHORT_EPG) "Provider quick guide" else "Guide"
        }
    }

    private fun mergeGuideRows(rows: List<ProgrammeEntity>, primary: String?, priority: (String) -> Int, name: (String) -> String): List<EpgProgramme> {
        if (rows.isEmpty()) return emptyList()
        // Ordered starts let each source check only the immediate available neighbors for an overlap.
        val out = java.util.TreeMap<Instant, EpgProgramme>()
        val groups = rows.groupBy { it.source }.entries.sortedWith(compareBy({ priority(it.key) }, { it.key }))
        for ((source, group) in groups) {
            val sourceName = name(source)
            for (p in dedupe(group.map { it.toModel() })) {
                if (out.floorEntry(p.start)?.value?.end?.isAfter(p.start) == true) continue
                if (out.ceilingKey(p.start)?.isBefore(p.end) == true) continue
                out[p.start] = p.copy(channelID = primary ?: p.channelID, guideSourceName = sourceName)
            }
        }
        return out.values.toList()
    }

    fun programmesBlocking(epgId: String, from: Instant, to: Instant): List<EpgProgramme> {
        val id = epgId.lowercase()
        val ch = db.guide().primaryChannel(id) ?: db.guide().anyMappedChannel(id)
        return if (ch != null) mergedForChannel(ch.key, from, to) else dedupe(db.guide().programmesBlocking(listOf(id), from.epochSecond, to.epochSecond).map { it.toModel() })
    }

    private fun dedupe(list: List<EpgProgramme>): List<EpgProgramme> {
        val out = ArrayList<EpgProgramme>()
        for (p in list.sortedBy { it.start }) {
            val last = out.lastOrNull()
            if (last != null && (last.start == p.start || p.start.isBefore(last.end))) continue
            out += p
        }
        return out
    }

    /** Ask the saved provider for additional listings only when the local guide has a gap. */
    private val shortInFlight = HashSet<String>()
    private val shortRetryAt = LinkedHashMap<String, Instant>()
    suspend fun fillShortEpg(ch: LiveChannel): Boolean {
        if (!ch.key.contains("|xt") || settings.value.epgOverrides[ch.key] == "") return false
        val now = Instant.now()
        synchronized(shortInFlight) {
            if (shortRetryAt[ch.key]?.isAfter(now) == true || !shortInFlight.add(ch.key)) return false
        }
        var retrySeconds = 900L
        try {
            val pl = resolved().firstOrNull { it.source.id == ch.playlistID } ?: return false
            val acct = pl.xtreamAccount ?: return false
            val streamId = ch.key.substringAfter("|xt").substringBefore('#')
            val epgId = "xt:${ch.key}".lowercase()
            val progs = XtreamClient(acct, http).shortEpg(streamId, epgId, limit = 96)
            if (progs.isEmpty()) return false
            db.guide().replaceChannelProgrammes(SHORT_EPG, epgId, progs.map { ProgrammeEntity.from(SHORT_EPG, it) })
            retrySeconds = 3600L
            return true
        } catch (e: kotlinx.coroutines.CancellationException) {
            retrySeconds = 0
            throw e
        } catch (_: Exception) {
            return false
        } finally {
            synchronized(shortInFlight) {
                shortInFlight.remove(ch.key)
                if (retrySeconds > 0) shortRetryAt[ch.key] = now.plusSeconds(retrySeconds)
                while (shortRetryAt.size > 512) shortRetryAt.remove(shortRetryAt.keys.first())
            }
        }
    }

    fun toggleFavorite(key: String) = scope.launch {
        if (key in favorites.value) db.guide().removeFavorite(key) else db.guide().addFavorite(FavoriteEntity(key, db.guide().maxFavoritePosition() + 1))
    }

    fun moveFavorite(key: String, delta: Int) = scope.launch {
        val list = favorites.value.toMutableList()
        val i = list.indexOf(key); val j = i + delta
        if (i < 0 || j !in list.indices) return@launch
        list.removeAt(i); list.add(j, key)
        list.forEachIndexed { idx, k -> db.guide().addFavorite(FavoriteEntity(k, idx)) }
    }

    data class SearchResults(val programmes: List<Pair<LiveChannel, EpgProgramme>>, val channels: List<LiveChannel>)

    suspend fun search(text: String): SearchResults = withContext(Dispatchers.IO) {
        val q = text.trim()
        if (q.length < 2) return@withContext SearchResults(emptyList(), emptyList())
        val pattern = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        val chans = db.guide().searchChannels(pattern).map { it.toModel() }
        val now = Instant.now()
        val end = now.plusSeconds(com.aaron.nasmoviestv.core.livetv.GuideCatalog.days(settings.value.guideDays) * 86400L)
        val progs = db.guide().searchProgrammes(pattern, now.epochSecond, end.epochSecond)
        val byEpg = HashMap<Pair<String, String>, LiveChannel?>()
        val pairs = progs.mapNotNull { p ->
            val ch = byEpg.getOrPut(p.source to p.channel) { db.guide().mappedChannels(p.source, p.channel).firstOrNull()?.toModel() ?: db.guide().channelsForEpg(p.channel).firstOrNull()?.toModel() } ?: return@mapNotNull null
            val merged = mergedForChannel(ch.key, Instant.ofEpochSecond(p.start), Instant.ofEpochSecond(p.stop ?: p.start + 1800)).firstOrNull { it.start.epochSecond == p.start && it.title == p.title } ?: return@mapNotNull null
            ch to merged
        }.distinctBy { it.first.key + it.second.start }
        SearchResults(pairs, chans)
    }

    fun channelCount() = channels.value.size

    data class EpgChoice(val id: String, val name: String)

    /** XMLTV channels from all merged guides, for "Match guide…" (filtered by every typed word). */
    suspend fun epgChoices(query: String): List<EpgChoice> = withContext(Dispatchers.IO) {
        val words = com.aaron.nasmoviestv.core.TextNorm.normalize(query).split(' ').filter { it.isNotEmpty() }
        db.guide().epgChannels().filter { !it.source.endsWith("~staging") }
            .map { EpgChoice(it.id, it.names.split('\u001f').firstOrNull { n -> n.isNotBlank() } ?: it.id) }
            .distinctBy { it.id }
            .filter { ch -> val hay = com.aaron.nasmoviestv.core.TextNorm.normalize(ch.name + " " + ch.id); words.all { hay.contains(it) } }
            .sortedBy { it.name.lowercase() }.take(200)
    }

    /** Manual guide match (null = back to automatic, "" = no guide). */
    fun setGuideOverride(key: String, epgId: String?) = scope.launch(Dispatchers.IO) {
        settings.update { s -> s.copy(epgOverrides = if (epgId == null) s.epgOverrides - key else s.epgOverrides + (key to epgId)) }
        mutex.withLock { remap() }
        onGuideRefreshed?.invoke()
        status.value = status.value.copy(lastRefresh = Instant.now())
    }

    companion object { const val SHORT_EPG = "xtream-short-epg" }
}
