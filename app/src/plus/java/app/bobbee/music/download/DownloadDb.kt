package app.bobbee.music.download

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** Where a download is up to. */
enum class JobState { Waiting, Downloading, Converting, Done, Skipped, Failed;
    val active: Boolean get() = this == Waiting || this == Downloading || this == Converting
}

/** How a song skipped or copied was found already there. */
enum class Found {
    /** A file of the user's in the playlist's folder already, with the same title, first artist and length. */
    Folder,
    /** Bobbee+'s own copy, elsewhere. */
    Own,
    /** Bobbee+'s own copy in the playlist's folder already (a download of the same playlist before). */
    OwnFolder,
    /** A file of the user's own, not one this app made, with the same title, first artist and length. */
    Library,
}

/**
 * One song to download, and how it's going. The album fields are set when it came from an album, which gives the
 * track's number and the album's name. [groupId] is the set it was queued with (null for a song on its own, saved by
 * artist and album), [place] its place in that set's list.
 */
@Entity(tableName = "jobs", indices = [Index("state"), Index("groupId")])
data class JobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbUrl: String?,
    val durationMs: Long,
    val format: String,
    val mp3Kbps: Int,
    val albumName: String? = null,
    val albumArtist: String? = null,
    val trackNo: Int? = null,
    val trackTotal: Int? = null,
    val state: String = JobState.Waiting.name,
    /** 0..1 while downloading or converting. */
    val progress: Float? = null,
    /** Failed: one line saying why. Done or skipped: where the file is. */
    val note: String? = null,
    /** Failed: whether trying again could help. */
    val retry: Boolean = false,
    /** Download it even if it's already there (the second time). */
    val again: Boolean = false,
    val added: Long = System.currentTimeMillis(),
    val finished: Long? = null,
    val groupId: Long? = null,
    @ColumnInfo(defaultValue = "0") val place: Int = 0,
    /** Skipped or copied: how it was found already there ([Found]). */
    val found: String? = null,
    /** The Bobbee playlist item this song was added as (by its group's "Add to a playlist"). */
    val listItem: Long? = null,
) {
    val jobState: JobState get() = JobState.valueOf(state)
    val as_: DownloadAs get() = DownloadAs(DownloadFormat.valueOf(format), mp3Kbps)
    val foundAs: Found? get() = found?.let { f -> Found.entries.firstOrNull { it.name == f } }
    /** Found as Bobbee+'s own copy: downloading it again replaces that copy, rather than saving one beside it. */
    val foundOwn: Boolean get() = foundAs == Found.Own || foundAs == Found.OwnFolder
}

/**
 * The songs queued together, and where they go: [folder] is `Music/<name>/` for "One folder for this playlist" (null:
 * by artist and album), [playlistId] the Bobbee playlist they're added to. [isSet] for a playlist, album or "Download
 * all" (shown under a heading on the Downloads screen); a song on its own with a folder or playlist has a group too.
 */
@Entity(tableName = "job_groups")
data class GroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val folder: String?,
    val playlistId: Long?,
    val isSet: Boolean,
    val size: Int,
    val created: Long = System.currentTimeMillis(),
)

/**
 * A Bobbee playlist item Bobbee+ added ("Add to a playlist"). Only these place a set's later songs: songs the user put
 * in the playlist themselves stay as they are, and the set doesn't weave itself in among them. Kept after the Downloads
 * list is cleared, so the same playlist downloaded again still slots a missing song in where it belongs.
 */
@Entity(tableName = "added_items")
data class AddedItem(@PrimaryKey val itemId: Long)

/**
 * A file Bobbee+ made of a song: downloaded, or copied into a playlist's folder (then [format] is the file's own, as
 * its extension says). One song can have several (its album's folder, a playlist's). A song is only treated
 * as downloaded while its file is still there.
 */
@Entity(tableName = "saved", primaryKeys = ["path"], indices = [Index("videoId")])
data class SavedEntity(val videoId: String, val format: String, val path: String, val uri: String, val at: Long) {
    /** Its folder as MediaStore's relative path, `Music/…/`. */
    val folder: String get() = relativeFolder(path)
}

/** `/storage/emulated/0/Music/A/B/x.m4a` → `Music/A/B/`. */
internal fun relativeFolder(path: String): String {
    val dir = path.substringBeforeLast('/')
    val i = dir.indexOf("/Music/")
    return if (i >= 0) dir.substring(i + 1) + "/" else if (dir.endsWith("/Music")) "Music/" else "$dir/"
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM jobs ORDER BY id")
    fun jobs(): Flow<List<JobEntity>>

    @Query("SELECT * FROM jobs WHERE id = :id")
    suspend fun job(id: Long): JobEntity?

    @Query("SELECT * FROM jobs WHERE state = 'Waiting' ORDER BY id LIMIT 1")
    suspend fun nextWaiting(): JobEntity?

    @Query("SELECT COUNT(*) FROM jobs WHERE state IN ('Waiting', 'Downloading', 'Converting')")
    suspend fun activeCount(): Int

    /** What's waiting or running: the song, its format and where it goes, so the same song isn't queued twice for one place. */
    @Query("SELECT j.videoId || '/' || j.format || '/' || LOWER(COALESCE(g.folder, '')) FROM jobs j LEFT JOIN job_groups g ON g.id = j.groupId WHERE j.state IN ('Waiting', 'Downloading', 'Converting')")
    suspend fun pendingKeys(): List<String>

    @Insert suspend fun insert(jobs: List<JobEntity>): List<Long>

    @Query("SELECT * FROM job_groups ORDER BY id")
    fun groups(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM job_groups WHERE id = :id")
    suspend fun group(id: Long): GroupEntity?

    @Insert suspend fun insertGroup(g: GroupEntity): Long

    @Query("SELECT * FROM jobs WHERE groupId = :groupId ORDER BY place")
    suspend fun jobsOf(groupId: Long): List<JobEntity>

    @Query("UPDATE jobs SET listItem = :item WHERE id = :id")
    suspend fun setListItem(id: Long, item: Long?)

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun added(item: AddedItem)

    @Query("SELECT itemId FROM added_items WHERE itemId IN (:ids)")
    suspend fun addedAmong(ids: List<Long>): List<Long>

    @Query("DELETE FROM jobs WHERE groupId = :groupId AND state IN ('Done', 'Skipped', 'Failed')")
    suspend fun clearFinishedOf(groupId: Long)

    /** Groups with no songs left on the list go too. */
    @Query("DELETE FROM job_groups WHERE id NOT IN (SELECT DISTINCT groupId FROM jobs WHERE groupId IS NOT NULL)")
    suspend fun dropEmptyGroups()

    @Query("UPDATE jobs SET state = 'Failed', note = 'Cancelled', retry = 1, progress = NULL, finished = :at WHERE state = 'Waiting' AND groupId = :groupId")
    suspend fun cancelWaitingOf(groupId: Long, at: Long)

    @Upsert suspend fun update(job: JobEntity)

    @Query("UPDATE jobs SET state = :state, progress = :progress WHERE id = :id")
    suspend fun setState(id: Long, state: String, progress: Float?)

    /** Jobs left half done when the app was stopped go back to waiting. */
    @Query("UPDATE jobs SET state = 'Waiting', progress = NULL WHERE state IN ('Downloading', 'Converting')")
    suspend fun resetUnfinished()

    @Query("DELETE FROM jobs WHERE id = :id AND state NOT IN ('Downloading', 'Converting')")
    suspend fun remove(id: Long)

    @Query("DELETE FROM jobs WHERE state IN ('Done', 'Skipped', 'Failed')")
    suspend fun clearFinished()

    @Query("UPDATE jobs SET state = 'Failed', note = 'Cancelled', retry = 1, progress = NULL, finished = :at WHERE state = 'Waiting'")
    suspend fun cancelWaiting(at: Long)

    @Query("SELECT * FROM saved")
    fun saved(): Flow<List<SavedEntity>>

    /** Every file Bobbee+ made of [videoId], newest first. */
    @Query("SELECT * FROM saved WHERE videoId = :videoId ORDER BY at DESC")
    suspend fun savedOf(videoId: String): List<SavedEntity>

    @Query("SELECT path FROM saved")
    suspend fun savedPaths(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun remember(s: SavedEntity)

    @Query("DELETE FROM saved WHERE path = :path")
    suspend fun forget(path: String)
}

/** Bobbee+'s own database, `downloads.db`: Bobbee's own (`bobbee.db`) stays exactly Bobbee's. */
@Database(entities = [JobEntity::class, SavedEntity::class, GroupEntity::class, AddedItem::class], version = 4, exportSchema = false)
abstract class DownloadDatabase : RoomDatabase() {
    abstract fun downloads(): DownloadDao

    companion object {
        fun create(context: Context): DownloadDatabase =
            Room.databaseBuilder(context, DownloadDatabase::class.java, "downloads.db").addMigrations(V1_V2, V2_V3, V3_V4).build()

        /** plus.4: sets (groups) with their folder and playlist, each song's place, and a song's several files. */
        val V1_V2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE jobs ADD COLUMN groupId INTEGER")
                db.execSQL("ALTER TABLE jobs ADD COLUMN place INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE jobs ADD COLUMN found TEXT")
                db.execSQL("ALTER TABLE jobs ADD COLUMN listItem INTEGER")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_jobs_groupId ON jobs (groupId)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS job_groups (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, folder TEXT, " +
                        "playlistId INTEGER, isSet INTEGER NOT NULL, size INTEGER NOT NULL, created INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE saved_new (videoId TEXT NOT NULL, format TEXT NOT NULL, path TEXT NOT NULL, uri TEXT NOT NULL, " +
                        "at INTEGER NOT NULL, PRIMARY KEY(path))",
                )
                db.execSQL("INSERT OR REPLACE INTO saved_new (videoId, format, path, uri, at) SELECT videoId, format, path, uri, at FROM saved ORDER BY at")
                db.execSQL("DROP TABLE saved")
                db.execSQL("ALTER TABLE saved_new RENAME TO saved")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_saved_videoId ON saved (videoId)")
            }
        }

        /** plus.4: the playlist items Bobbee+ added, which place a set's later songs. */
        val V2_V3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS added_items (itemId INTEGER NOT NULL, PRIMARY KEY(itemId))")
            }
        }

        /**
         * plus.5, data only: a song skipped before plus.4 says nothing of how it was found, so its row offered "Download
         * anyway" even when what it found was Bobbee+'s own copy (plus.3 only skipped for that, or for a file of the
         * user's). The rows whose file is one of Bobbee+'s records are marked as its own: they say "Download again".
         */
        val V3_V4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(OLD_OWN_SKIPS)
            }
        }

        /** Marks old skipped rows (no [JobEntity.found]) whose file is one of Bobbee+'s own as [Found.Own]. */
        internal const val OLD_OWN_SKIPS =
            "UPDATE jobs SET found = 'Own' WHERE found IS NULL AND state = 'Skipped' AND EXISTS " +
                "(SELECT 1 FROM saved WHERE saved.videoId = jobs.videoId AND saved.path = jobs.note COLLATE NOCASE)"
    }
}
