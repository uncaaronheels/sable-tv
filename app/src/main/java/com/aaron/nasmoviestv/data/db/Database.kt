package com.aaron.nasmoviestv.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Embedded
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import com.aaron.nasmoviestv.core.FolderRole
import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import kotlinx.coroutines.flow.Flow
import java.time.Instant

@Entity(tableName = "channels", indices = [Index("grp"), Index("epgId"), Index("playlistId")])
data class ChannelEntity(
    @PrimaryKey val key: String, val playlistId: String, val sortIndex: Int, val number: Int?, val name: String,
    val tvgId: String?, val tvgName: String?, val logo: String?, val grp: String?, val streamUrl: String, val hlsUrl: String?,
    val userAgent: String?, val referrer: String?, val catchup: String?, val catchupDays: Int?, val catchupSource: String?, val epgId: String?,
) {
    fun toModel() = LiveChannel(key, playlistId, name, tvgId, tvgName, logo, grp, number, streamUrl, hlsUrl, catchup, catchupDays, catchupSource, userAgent, referrer, sortIndex)
    companion object {
        fun from(c: LiveChannel) = ChannelEntity(c.key, c.playlistID, c.sortIndex, c.number, c.name, c.tvgID, c.tvgName, c.logo, c.group, c.streamURL, c.hlsURL, c.userAgent, c.referrer, c.catchup, c.catchupDays, c.catchupSource, null)
    }
}

@Entity(tableName = "programmes", indices = [Index("channel", "start"), Index("stop"), Index("source"), Index("title")])
data class ProgrammeEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val source: String, val channel: String, val start: Long, val stop: Long?, val title: String, val subtitle: String?, val descr: String?,
    val categories: String, val season: Int?, val episode: Int?, val episodeLabel: String?, val isNew: Boolean, val prevShown: Boolean, val icon: String?,
) {
    fun toModel() = EpgProgramme(channel, Instant.ofEpochSecond(start), stop?.let { Instant.ofEpochSecond(it) }, title, subtitle, descr,
        if (categories.isEmpty()) emptyList() else categories.split('\u001f'), season, episode, episodeLabel, isNew, prevShown, icon)
    companion object {
        fun from(source: String, p: EpgProgramme) = ProgrammeEntity(0, source, p.channelID.lowercase(), p.start.epochSecond, p.stop?.epochSecond, p.title, p.subtitle, p.desc,
            p.categories.joinToString("\u001f"), p.season, p.episode, p.episodeLabel, p.isNew, p.previouslyShown, p.icon)
    }
}

@Entity(tableName = "epg_channels", primaryKeys = ["source", "id"])
data class EpgChannelEntity(val source: String, val id: String, val names: String, val icon: String?)

@Entity(tableName = "channel_epg", primaryKeys = ["channelKey", "source"], indices = [Index(value = ["source", "epgId"])])
data class ChannelEpgEntity(val channelKey: String, val source: String, val epgId: String)

@Entity(tableName = "favorites")
data class FavoriteEntity(@PrimaryKey val channelKey: String, val position: Int)

@Entity(tableName = "resume")
data class ResumeEntity(@PrimaryKey val id: String, val title: String, val position: Double, val duration: Double, val lastWatched: Long)

@Entity(tableName = "library", indices = [Index("role"), Index("sourceId")])
data class LibraryEntity(@PrimaryKey val id: String, val sourceId: String, val path: String, val size: Long, val modified: Long, val role: String, val rootFolder: String) {
    fun toModel() = LibraryItem(sourceId, path, size, modified, runCatching { FolderRole.valueOf(role) }.getOrDefault(FolderRole.MOVIES), rootFolder)
    companion object { fun from(i: LibraryItem) = LibraryEntity(i.id, i.sourceId, i.path, i.size, i.modified, i.role.name, i.rootFolder) }
}

@Entity(tableName = "meta_cache")
data class MetaCacheEntity(@PrimaryKey val key: String, val json: String?, val fetchedAt: Long)

@Entity(tableName = "kv")
data class KvEntity(@PrimaryKey val key: String, val value: String)

data class GroupCount(val grp: String, val n: Int)

// Query-only projection: no schema or migration changes.
data class GuideBatchRow(val lineupKey: String, val mapped: Boolean, @Embedded val programme: ProgrammeEntity)
data class GuideBatchChannel(val key: String, val epgId: String?)
data class GuideIconRow(val source: String, val id: String, val icon: String)

@Dao
interface GuideDao {
    @Query("SELECT * FROM channels ORDER BY playlistId, sortIndex") suspend fun channels(): List<ChannelEntity>
    @Query("SELECT * FROM channels ORDER BY playlistId, sortIndex") fun channelsBlocking(): List<ChannelEntity>
    @Query("SELECT * FROM channels ORDER BY playlistId, sortIndex") fun channelsFlow(): Flow<List<ChannelEntity>>
    @Query("SELECT * FROM channels WHERE `key` = :key") fun channel(key: String): ChannelEntity?
    @Query("SELECT `key`, epgId FROM channels WHERE `key` IN (:keys)")
    fun guideBatchChannels(keys: List<String>): List<GuideBatchChannel>
    @Query("""SELECT m.channelKey AS lineupKey, 1 AS mapped, p.*
        FROM channel_epg m JOIN programmes p ON p.channel = m.epgId AND p.source = m.source
        WHERE m.channelKey IN (:keys) AND p.start < :to AND COALESCE(p.stop, p.start+1800) > :from
        UNION ALL
        SELECT c.`key` AS lineupKey, 0 AS mapped, p.*
        FROM channels c JOIN programmes p ON p.channel = c.epgId
        WHERE c.`key` IN (:keys) AND p.source <> :quickSource AND p.start < :to AND COALESCE(p.stop, p.start+1800) > :from
        UNION ALL
        SELECT c.`key` AS lineupKey, 0 AS mapped, p.*
        FROM channels c JOIN programmes p ON p.channel = lower('xt:' || c.`key`) AND p.source = :quickSource
        WHERE c.`key` IN (:keys) AND p.start < :to AND COALESCE(p.stop, p.start+1800) > :from""")
    fun guideBatchRows(keys: List<String>, from: Long, to: Long, quickSource: String): List<GuideBatchRow>
    @Query("DELETE FROM programmes WHERE source = :source AND channel = :channel")
    suspend fun deleteChannelProgrammes(source: String, channel: String)
    @Transaction suspend fun replaceChannelProgrammes(source: String, channel: String, rows: List<ProgrammeEntity>) {
        deleteChannelProgrammes(source, channel)
        insertProgrammes(rows)
    }
    @Query("SELECT grp, COUNT(*) AS n FROM channels WHERE grp IS NOT NULL AND grp <> '' GROUP BY grp ORDER BY MIN(playlistId || printf('%08d', sortIndex))") suspend fun groups(): List<GroupCount>
    @Query("SELECT COUNT(*) FROM channels") fun channelCount(): Int
    @Query("DELETE FROM channels WHERE playlistId = :playlistId") suspend fun deleteChannels(playlistId: String)
    @Query("DELETE FROM channels WHERE playlistId NOT IN (:keep)") suspend fun deleteChannelsExcept(keep: List<String>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertChannels(list: List<ChannelEntity>)
    @Transaction suspend fun replaceChannels(playlistId: String, list: List<ChannelEntity>) { deleteChannels(playlistId); insertChannels(list) }
    @Query("UPDATE channels SET epgId = :epgId WHERE `key` = :key") suspend fun setEpgId(key: String, epgId: String?)

    @Insert suspend fun insertProgrammes(list: List<ProgrammeEntity>)
    @Insert fun insertProgrammesBlocking(list: List<ProgrammeEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun insertEpgChannelsBlocking(list: List<EpgChannelEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertEpgChannels(list: List<EpgChannelEntity>)
    @Query("DELETE FROM programmes WHERE source = :source") suspend fun deleteProgrammes(source: String)
    @Query("DELETE FROM epg_channels WHERE source = :source") suspend fun deleteEpgChannels(source: String)
    @Query("UPDATE programmes SET source = :to WHERE source = :from") suspend fun renameProgrammeSource(from: String, to: String)
    @Query("UPDATE epg_channels SET source = :to WHERE source = :from") suspend fun renameEpgChannelSource(from: String, to: String)
    @Transaction suspend fun swapIn(staging: String, source: String) {
        deleteProgrammes(source); deleteEpgChannels(source); renameProgrammeSource(staging, source); renameEpgChannelSource(staging, source)
    }
    @Query("SELECT DISTINCT source FROM programmes UNION SELECT DISTINCT source FROM epg_channels") suspend fun epgSources(): List<String>
    @Query("""UPDATE programmes SET stop = COALESCE((SELECT MIN(p2.start) FROM programmes p2 WHERE p2.channel = programmes.channel AND p2.source = programmes.source AND p2.start > programmes.start), start + 1800) WHERE stop IS NULL AND source = :source""")
    suspend fun fillMissingStops(source: String)
    @Query("DELETE FROM programmes WHERE COALESCE(stop, start + 1800) < :before OR start > :after") suspend fun prune(before: Long, after: Long)
    @Query("SELECT * FROM epg_channels") suspend fun epgChannels(): List<EpgChannelEntity>
    @Query("SELECT source, id, icon FROM epg_channels WHERE icon IS NOT NULL AND TRIM(icon) <> '' AND source NOT LIKE '%~staging' ORDER BY source, id")
    suspend fun guideIcons(): List<GuideIconRow>
    @Query("SELECT * FROM channel_epg") suspend fun allMappings(): List<ChannelEpgEntity>
    @Query("SELECT DISTINCT channel FROM programmes") suspend fun programmeChannels(): List<String>

    @Query("SELECT * FROM programmes WHERE channel IN (:channels) AND COALESCE(stop, start + 1800) > :from AND start < :to ORDER BY start, source")
    suspend fun programmes(channels: List<String>, from: Long, to: Long): List<ProgrammeEntity>
    @Query("SELECT * FROM programmes WHERE channel IN (:channels) AND COALESCE(stop, start + 1800) > :from AND start < :to ORDER BY start, source")
    fun programmesBlocking(channels: List<String>, from: Long, to: Long): List<ProgrammeEntity>
    @Query("SELECT DISTINCT p.* FROM programmes p JOIN channel_epg m ON p.source=m.source AND p.channel=m.epgId WHERE (p.title LIKE :pattern ESCAPE '\\' OR p.subtitle LIKE :pattern ESCAPE '\\' OR p.descr LIKE :pattern ESCAPE '\\') AND COALESCE(p.stop, p.start + 1800) > :now AND p.start < :end ORDER BY p.start LIMIT :limit")
    suspend fun searchProgrammes(pattern: String, now: Long, end: Long, limit: Int = 300): List<ProgrammeEntity>
    @Query("SELECT * FROM channels WHERE name LIKE :pattern ESCAPE '\\' ORDER BY playlistId, sortIndex LIMIT 60") suspend fun searchChannels(pattern: String): List<ChannelEntity>
    @Query("SELECT * FROM channels WHERE epgId = :epgId") suspend fun channelsForEpg(epgId: String): List<ChannelEntity>

    @Query("DELETE FROM channel_epg") suspend fun clearMappings()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertMappings(list: List<ChannelEpgEntity>)
    @Transaction suspend fun replaceMappings(list: List<ChannelEpgEntity>) { clearMappings(); list.chunked(1000).forEach { insertMappings(it) } }
    @Transaction suspend fun applyGuideMappings(primaryUpdates: Map<String, String?>, mappings: List<ChannelEpgEntity>) {
        // Commit once: a large match pass should not retrigger a full channelsFlow query per channel.
        primaryUpdates.forEach { (key, id) -> setEpgId(key, id) }
        replaceMappings(mappings)
    }
    @Query("SELECT p.* FROM programmes p JOIN channel_epg m ON p.source=m.source AND p.channel=m.epgId WHERE m.channelKey=:key AND COALESCE(p.stop, p.start+1800)>:from AND p.start<:to ORDER BY p.start")
    fun mappedProgrammes(key: String, from: Long, to: Long): List<ProgrammeEntity>
    @Query("SELECT c.* FROM channels c JOIN channel_epg m ON c.`key`=m.channelKey WHERE m.source=:source AND m.epgId=:id")
    suspend fun mappedChannels(source: String, id: String): List<ChannelEntity>
    @Query("SELECT * FROM channels WHERE epgId=:id LIMIT 1") fun primaryChannel(id: String): ChannelEntity?
    @Query("SELECT c.* FROM channels c JOIN channel_epg m ON c.`key`=m.channelKey WHERE m.epgId=:id LIMIT 1") fun anyMappedChannel(id: String): ChannelEntity?
    @Query("SELECT DISTINCT channel FROM programmes WHERE source=:source") suspend fun programmeChannelsForSource(source: String): List<String>
    @Query("SELECT * FROM favorites ORDER BY position") fun favoritesFlow(): Flow<List<FavoriteEntity>>
    @Query("SELECT * FROM favorites ORDER BY position") suspend fun favorites(): List<FavoriteEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun addFavorite(f: FavoriteEntity)
    @Query("DELETE FROM favorites WHERE channelKey = :key") suspend fun removeFavorite(key: String)
    @Query("SELECT COALESCE(MAX(position), 0) FROM favorites") suspend fun maxFavoritePosition(): Int
}

@Dao
interface LibraryDao {
    @Query("SELECT * FROM library") fun allFlow(): Flow<List<LibraryEntity>>
    @Query("SELECT * FROM library") suspend fun all(): List<LibraryEntity>
    @Query("DELETE FROM library WHERE sourceId = :sourceId") suspend fun deleteSource(sourceId: String)
    @Query("DELETE FROM library WHERE sourceId NOT IN (:keep)") suspend fun deleteSourcesExcept(keep: List<String>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(list: List<LibraryEntity>)
    @Transaction suspend fun replaceSource(sourceId: String, list: List<LibraryEntity>) { deleteSource(sourceId); insert(list) }
    @Query("DELETE FROM library WHERE id = :id") suspend fun delete(id: String)

    @Query("SELECT * FROM resume ORDER BY lastWatched DESC") fun resumeFlow(): Flow<List<ResumeEntity>>
    @Query("SELECT * FROM resume WHERE id = :id") suspend fun resume(id: String): ResumeEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveResume(r: ResumeEntity)
    @Query("DELETE FROM resume WHERE id = :id") suspend fun deleteResume(id: String)

    @Query("SELECT * FROM meta_cache WHERE `key` = :key") suspend fun meta(key: String): MetaCacheEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveMeta(m: MetaCacheEntity)
    @Query("DELETE FROM meta_cache") suspend fun clearMeta()

    @Query("SELECT value FROM kv WHERE `key` = :key") fun kv(key: String): String?
    @Query("SELECT * FROM kv WHERE `key` IN (:keys)") fun guideMetadata(keys: List<String>): List<KvEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun setKv(e: KvEntity)
}

@Database(
    entities = [ChannelEntity::class, ProgrammeEntity::class, EpgChannelEntity::class, FavoriteEntity::class, ResumeEntity::class,
        LibraryEntity::class, MetaCacheEntity::class, KvEntity::class, ChannelEpgEntity::class],
    version = 2, exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun guide(): GuideDao
    abstract fun library(): LibraryDao

    companion object {
        fun create(context: Context): AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, "nasmovies.db")
            .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
             .addMigrations(object : androidx.room.migration.Migration(1, 2) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS channel_epg (channelKey TEXT NOT NULL, source TEXT NOT NULL, epgId TEXT NOT NULL, PRIMARY KEY(channelKey, source))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS index_channel_epg_source_epgId ON channel_epg(source, epgId)")
                }
            })
            .build()
    }
}
