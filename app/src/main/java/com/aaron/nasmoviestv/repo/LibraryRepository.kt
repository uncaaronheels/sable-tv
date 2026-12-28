package com.aaron.nasmoviestv.repo

import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.FolderRole
import com.aaron.nasmoviestv.core.LibraryFolders
import com.aaron.nasmoviestv.core.Library
import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.TextNorm
import com.aaron.nasmoviestv.core.TvShow
import com.aaron.nasmoviestv.core.tmdb.TmdbClient
import com.aaron.nasmoviestv.core.tmdb.TmdbEpisode
import com.aaron.nasmoviestv.core.tmdb.TmdbMeta
import com.aaron.nasmoviestv.data.SecureStore
import com.aaron.nasmoviestv.data.SettingsStore
import com.aaron.nasmoviestv.data.db.AppDatabase
import com.aaron.nasmoviestv.data.db.LibraryEntity
import com.aaron.nasmoviestv.data.db.MetaCacheEntity
import com.aaron.nasmoviestv.data.db.ResumeEntity
import com.aaron.nasmoviestv.smb.SmbClient
import com.aaron.nasmoviestv.storage.Destinations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.OkHttpClient

data class ScanStatus(val scanning: Boolean = false, val message: String? = null, val errors: Map<String, String> = emptyMap())

class LibraryRepository(
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val secure: SecureStore,
    private val destinations: Destinations,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
) {
    private val shieldItems = MutableStateFlow<List<LibraryItem>>(emptyList())
    val status = MutableStateFlow(ScanStatus())

    val items: StateFlow<List<LibraryItem>> = combine(db.library().allFlow(), shieldItems) { rows, shield ->
        rows.map { it.toModel() } + shield
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val movies = items.map { list -> Library.sort(list.filter { it.role == FolderRole.MOVIES }, settings.value.librarySort) }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    val shows: StateFlow<List<TvShow>> = items.map { Library.groupShows(it) }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    val recordings = items.map { list -> list.filter { it.role == FolderRole.RECORDINGS }.sortedByDescending { it.modified } }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    val resume = db.library().resumeFlow().stateIn(scope, SharingStarted.Eagerly, emptyList())

    fun client(sourceId: String): SmbClient? = settings.value.sources.firstOrNull { it.id == sourceId }?.let { SmbClient(it, secure.get(SecureStore.smbPassword(it.id))) }

    private val scanMutex = Mutex()

    fun refresh() = scope.launch { scanAll() }

    suspend fun scanAll() = scanMutex.withLock {
        status.value = ScanStatus(true, "Scanning your NAS…")
        val errors = HashMap<String, String>()
        val sources = settings.value.sources.filter { it.enabled }
        for (src in sources) {
            val smb = SmbClient(src, secure.get(SecureStore.smbPassword(src.id)))
            val found = mutableListOf<LibraryItem>()
            var ok = false
            for (folder in LibraryFolders.scanRoots(src.folders)) {
                try { found += smb.scan(folder.path, folder.role).mapNotNull { LibraryFolders.resolve(src.folders, it) }; ok = true }
                catch (e: Exception) { errors["${src.name} ${folder.path}"] = e.message ?: "Scan failed" }
            }
            if (ok) db.library().replaceSource(src.id, found.distinctBy { it.id }.map { LibraryEntity.from(it) })
        }
        db.library().deleteSourcesExcept(sources.map { it.id }.ifEmpty { listOf("-") })
        shieldItems.value = withContext(Dispatchers.IO) { runCatching { destinations.scanShield() }.getOrDefault(emptyList()) }
        status.value = ScanStatus(false, if (errors.isEmpty()) null else "Some folders couldn't be read", errors)
    }

    /** Full NAS rescan at most every 6 hours on launch (the user can always press Rescan). */
    fun refreshIfStale() = scope.launch(Dispatchers.IO) {
        // Stored as "<millis>|<sources signature>": a changed source list (added/edited/folders) forces a rescan.
        val sig = settings.value.sources.filter { it.enabled }.joinToString(";") { src -> src.id + "@" + src.host + "/" + src.share + ":" + src.folders.joinToString(",") { it.path + "=" + it.role } }.hashCode().toString()
        val stored = runCatching { db.library().kv("library.lastScan") }.getOrNull()
        val last = stored?.substringBefore('|')?.toLongOrNull() ?: 0L
        if (stored == null || stored.substringAfter('|', "") != sig || System.currentTimeMillis() - last > 6 * 3600_000L) {
            scanAll()
            runCatching { db.library().setKv(com.aaron.nasmoviestv.data.db.KvEntity("library.lastScan", "${System.currentTimeMillis()}|$sig")) }
        } else shieldItems.value = runCatching { destinations.scanShield() }.getOrDefault(emptyList())
    }

    fun rescanShield() = scope.launch(Dispatchers.IO) { shieldItems.value = runCatching { destinations.scanShield() }.getOrDefault(emptyList()) }

    // Resume (ResumeStore.swift rules)
    private val resumeWrites = Mutex()
    suspend fun resumeFor(id: String): ResumeEntity? = resumeWrites.withLock { db.library().resume(id) }
    fun saveProgress(id: String, title: String, position: Double, duration: Double) = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        if (!position.isFinite() || position < 0) return@launch
        val checkpoint = ResumeEntity(id, title, position, if (duration.isFinite() && duration > 0) duration else 0.0, System.currentTimeMillis())
        resumeWrites.withLock { db.library().saveResume(checkpoint) }
    }
    fun forget(id: String) = scope.launch(start = CoroutineStart.UNDISPATCHED) { resumeWrites.withLock { db.library().deleteResume(id) } }

    companion object {
        const val MIN_RESUME = 10.0
        fun isFinished(pos: Double, dur: Double) = dur > 0 && (pos / dur >= 0.95 || dur - pos <= minOf(120.0, dur * 0.1))
        fun shouldOffer(r: ResumeEntity?) = r != null && r.position >= MIN_RESUME && !isFinished(r.position, r.duration)
    }

    // Limit concurrent requests during rapid scrolling and coalesce work for the same title.
    private val metaSlots = Semaphore(4)
    private val metaLocks = List(32) { Mutex() }
    private val metaWrites = Mutex()
    private val _metaRevision = MutableStateFlow(0L)
    val metaRevision: StateFlow<Long> = _metaRevision

    private fun tmdb(): TmdbClient? {
        if (!settings.value.tmdbEnabled) return null
        val key = secure.get(SecureStore.TMDB_KEY)?.takeIf { it.isNotBlank() } ?: return null
        return TmdbClient(key, http)
    }

    private suspend fun detailsOrBasic(client: TmdbClient, basic: TmdbMeta): TmdbMeta =
        try { client.details(basic) } catch (e: CancellationException) { throw e }
        catch (_: Exception) { basic }

    /** Cards need artwork, not a second HTTP call for plot, cast and runtime. */
    suspend fun movieArtwork(item: LibraryItem): TmdbMeta? {
        val info = item.cleaned
        val key = "movie-art-v2|" + TextNorm.normalize(info.title) + "|" + (info.year ?: "")
        return cached(key) { it.searchMovie(info.title, info.year) }
    }

    suspend fun movieMeta(item: LibraryItem): TmdbMeta? {
        val info = item.cleaned
        val key = "movie-meta-v2|" + TextNorm.normalize(info.title) + "|" + (info.year ?: "")
        val artwork = movieArtwork(item) ?: return null
        return cached(key) { client -> detailsOrBasic(client, artwork) } ?: artwork
    }

    suspend fun showMeta(show: TvShow): TmdbMeta? = cached("tv|" + TextNorm.normalize(show.name)) { client ->
        client.searchTv(show.name)?.let { detailsOrBasic(client, it) }
    }

    suspend fun seasonMeta(tvId: Int, season: Int): List<TmdbEpisode> {
        val key = "season|$tvId|$season"
        db.library().meta(key)?.json?.let { j -> return runCatching { AppJson.decodeFromString(ListSerializer(TmdbEpisode.serializer()), j) }.getOrDefault(emptyList()) }
        val c = tmdb() ?: return emptyList()
        val eps = runCatching { c.season(tvId, season) }.getOrNull() ?: return emptyList()
        db.library().saveMeta(MetaCacheEntity(key, AppJson.encodeToString(ListSerializer(TmdbEpisode.serializer()), eps), System.currentTimeMillis()))
        return eps
    }

    private suspend fun cached(key: String, fetch: suspend (TmdbClient) -> TmdbMeta?): TmdbMeta? {
        if (!settings.value.tmdbEnabled) return null
        val generation = metaRevision.value
        val stripe = metaLocks[(key.hashCode() and Int.MAX_VALUE) % metaLocks.size]
        return stripe.withLock {
            if (generation != metaRevision.value) return@withLock null
            val row = db.library().meta(key)
            val decoded = row?.json?.let { runCatching { AppJson.decodeFromString(TmdbMeta.serializer(), it) }.getOrNull() }
            val age = row?.let { System.currentTimeMillis() - it.fetchedAt }
            val ttl = when {
                decoded?.posterUrl != null -> 30 * 86_400_000L
                decoded != null -> 3_600_000L
                else -> 10 * 60_000L
            }
            if (age != null && age in 0 until ttl) return@withLock decoded
            val c = withContext(Dispatchers.IO) { tmdb() } ?: return@withLock null
            val result = try { metaSlots.withPermit { fetch(c) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { return@withLock decoded } // Transient provider failures are not cached.
            metaWrites.withLock save@{
                if (generation != metaRevision.value) return@save null
                db.library().saveMeta(MetaCacheEntity(key, result?.let { AppJson.encodeToString(TmdbMeta.serializer(), it) }, System.currentTimeMillis()))
                result
            }
        }
    }

    suspend fun clearMeta() = metaWrites.withLock {
        db.library().clearMeta()
        _metaRevision.value++
    }
}
