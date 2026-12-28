package com.aaron.nasmoviestv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.livetv.HttpFetcher
import com.aaron.nasmoviestv.core.realdebrid.RdAuth
import com.aaron.nasmoviestv.core.realdebrid.RealDebridClient
import com.aaron.nasmoviestv.data.SecureStore
import com.aaron.nasmoviestv.data.SettingsStore
import com.aaron.nasmoviestv.data.db.AppDatabase
import com.aaron.nasmoviestv.repo.DownloadEngine
import com.aaron.nasmoviestv.repo.LibraryRepository
import com.aaron.nasmoviestv.repo.LiveTvRepository
import com.aaron.nasmoviestv.repo.RecorderEngine
import com.aaron.nasmoviestv.service.RecorderService
import com.aaron.nasmoviestv.smb.SmbHttpProxy
import com.aaron.nasmoviestv.storage.Destinations
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Simple manual DI container: one instance of every repository for the whole app process. */
class NASMoviesApp : Application(), ImageLoaderFactory {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val http: OkHttpClient by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    val settings by lazy { SettingsStore(this) }
    val secure by lazy { SecureStore(this) }
    val db by lazy { AppDatabase.create(this) }
    val destinations by lazy { Destinations(this, settings, secure) }
    val library by lazy { LibraryRepository(db, settings, secure, destinations, http, scope) }
    val liveTv by lazy { LiveTvRepository(this, db, settings, secure, HttpFetcher(http), scope) }
    val recorder by lazy { RecorderEngine(this, settings, destinations, liveTv, scope) }
    val downloads by lazy { DownloadEngine(destinations, http, scope) }
    val smbProxy by lazy { SmbHttpProxy() }
    val catalog by lazy { com.aaron.nasmoviestv.repo.CatalogRepository(settings, secure, http, { realDebrid }, library, liveTv, File(cacheDir, "iptv-vod-metadata")) }
    val pulse by lazy { com.aaron.nasmoviestv.repo.TeamPulse(http) }
    val finder by lazy { com.aaron.nasmoviestv.repo.GameFinder(this) }
    val sports by lazy { com.aaron.nasmoviestv.repo.SportsRepository(settings, liveTv, http, cacheDir) }
    val realDebrid by lazy {
        val saved = secure.get(SecureStore.REAL_DEBRID)?.let { runCatching { AppJson.decodeFromString(RdAuth.serializer(), it) }.getOrNull() }
        RealDebridClient(saved, http, onAuthChange = { a -> secure.set(SecureStore.REAL_DEBRID, a?.let { AppJson.encodeToString(RdAuth.serializer(), it) }) })
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        val builtIn = com.aaron.nasmoviestv.core.sports.HomeTeams.favorites
        if (settings.value.sports.favoriteTeams != builtIn)
            settings.update { it.copy(sports = it.sports.copy(favoriteTeams = builtIn)) }
        RecorderService.createChannel(this)
        recorder.onChange = { RecorderService.sync(this) }
        recorder.onFinished = { library.refresh() }
        downloads.onChange = { RecorderService.sync(this) }
        downloads.onFinished = { library.refresh() }
        liveTv.onGuideRefreshed = {
            runCatching { recorder.expandSeries() }
            scope.launch { finder.scan() }
        }
        scope.launch {
            settings.state.map { it.sports }.distinctUntilChanged().collectLatest {
                RecorderService.sync(this@NASMoviesApp)
                finder.scan()
            }
        }
        RecorderService.sync(this)
        scope.launch {
            sports.teams.collectLatest {
                if (it.isNotEmpty() && settings.value.sports.autoTeams.isNotEmpty()) {
                    delay(1500)
                    finder.scan()
                }
            }
        }
        // Warm only configured catalogs, never block application launch or the UI.
        scope.launch {
            settings.state.map { it.playlists }.distinctUntilChanged().collectLatest { playlists ->
                if (playlists.none { it.enabled && it.kind == com.aaron.nasmoviestv.core.livetv.PlaylistSource.Kind.XTREAM }) return@collectLatest
                while (isActive) {
                    try { catalog.warmVod() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
                    delay(15 * 60_000L)
                }
            }
        }
        // Sable default Recording Location: Shield internal storage (Settings → Recording can change it).
        if (!settings.value.recordingDefaultApplied) settings.update { st ->
            val internal = runCatching { destinations.drives().firstOrNull { !it.removable } }.getOrNull()
            st.copy(recordingDefaultApplied = true, recorder = if (st.recorder.defaultDestination == null && internal != null)
                st.recorder.copy(defaultDestination = com.aaron.nasmoviestv.core.recording.SavedDestination(com.aaron.nasmoviestv.core.recording.SavedDestination.Kind.SHIELD_DRIVE, filePath = internal.path, label = "Shield internal storage")) else st.recorder)
        }
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this).okHttpClient(http).crossfade(true).build()

    companion object { lateinit var instance: NASMoviesApp; private set }
}
