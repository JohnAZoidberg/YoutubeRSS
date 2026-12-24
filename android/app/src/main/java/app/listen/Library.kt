package app.listen

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.work.*
import kotlinx.coroutines.flow.Flow
import java.util.concurrent.TimeUnit

@Entity
data class EpisodeDetails(
    @PrimaryKey val videoId: String,
    val title: String,
    val channel: String,
    val channelUrl: String,
    val description: String,
    val published: String?,
    val seconds: Long,
    val views: Long
)

val addEpisodeDetails = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE EpisodeDetails (
            videoId TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, channel TEXT NOT NULL,
            channelUrl TEXT NOT NULL, description TEXT NOT NULL, published TEXT,
            seconds INTEGER NOT NULL, views INTEGER NOT NULL)""")
    }
}

@Entity data class Playlist(@PrimaryKey val id: String, val title: String)
@Entity data class Video(@PrimaryKey val id: String, val title: String, val seconds: Long = 0,
                         val available: Boolean = true) : java.io.Serializable
@Entity(primaryKeys = ["listId","ordinal"])
data class Entry(val listId: String, val ordinal: Int, val videoId: String)
@Entity data class Progress(@PrimaryKey val videoId: String, val ms: Long, val finished: Boolean)
@Entity data class Queued(@PrimaryKey val videoId: String, val ordinal: Int)
data class Shelf(@Embedded val playlist: Playlist, val remaining: Int)
data class Episode(@Embedded val video: Video, val ms: Long?, val finished: Boolean?)
data class Snapshot(val playlist: Playlist, val videos: List<Video>)

enum class Edit { NOW, NEXT, END, REMOVE, MOVE }

fun edit(ids: List<String>, id: String, action: Edit, index: Int = 0): List<String> {
    if (action == Edit.MOVE && (ids.indexOf(id) <= 0 || index !in 1..ids.lastIndex)) return ids
    if (action in listOf(Edit.END, Edit.NEXT) && ids.firstOrNull() == id) return ids
    val result = (ids - id).toMutableList()
    when (action) {
        Edit.NOW -> result.add(0, id)
        Edit.NEXT -> result.add(minOf(1, result.size), id)
        Edit.END -> if (id !in ids) result.add(id) else return ids
        Edit.MOVE -> result.add(index, id)
        Edit.REMOVE -> Unit
    }
    return result
}

@Dao
abstract class Library {
    @Query("SELECT * FROM EpisodeDetails WHERE videoId=:id")
    abstract suspend fun details(id: String): EpisodeDetails?

    @Upsert abstract suspend fun save(details: EpisodeDetails)

    @Query("UPDATE Video SET title=:title, seconds=:seconds WHERE id=:id AND title=id")
    abstract suspend fun fillTitle(id: String, title: String, seconds: Long)

    @Query("""SELECT Playlist.*, count(Entry.videoId) AS remaining FROM Playlist
        LEFT JOIN Entry ON Entry.listId=Playlist.id AND NOT EXISTS
        (SELECT 1 FROM Progress WHERE Progress.videoId=Entry.videoId AND finished=1)
        GROUP BY Playlist.id ORDER BY title""")
    abstract fun shelves(): Flow<List<Shelf>>

    @Query("""SELECT Video.*, ms, finished FROM Entry JOIN Video ON Entry.videoId=Video.id
        LEFT JOIN Progress ON Progress.videoId=Video.id WHERE listId=:id ORDER BY ordinal""")
    abstract fun episodes(id: String): Flow<List<Episode>>

    @Query("""SELECT Video.*, ms, finished FROM Video LEFT JOIN Progress ON Progress.videoId=Video.id
        WHERE Video.id IN (:ids) ORDER BY title""")
    abstract fun downloads(ids: List<String>): Flow<List<Episode>>

    @Query("""SELECT Video.* FROM Queued JOIN Video ON Queued.videoId=Video.id ORDER BY ordinal""")
    abstract fun queue(): Flow<List<Video>>

    @Query("SELECT id FROM Playlist") abstract suspend fun subscriptions(): List<String>
    @Query("SELECT videoId FROM Queued ORDER BY ordinal") abstract suspend fun ids(): List<String>
    @Query("SELECT * FROM Progress WHERE videoId=:id") abstract suspend fun progress(id: String): Progress?
    @Query("DELETE FROM Entry WHERE listId=:id") abstract suspend fun clearEntries(id: String)
    @Query("DELETE FROM Queued") abstract suspend fun clearQueue()
    @Upsert abstract suspend fun save(value: Progress)
    @Upsert abstract suspend fun save(value: Playlist)
    @Upsert abstract suspend fun videos(values: List<Video>)
    @Insert abstract suspend fun entries(values: List<Entry>)
    @Insert abstract suspend fun enqueue(values: List<Queued>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun ensure(video: Video)

    @Transaction
    open suspend fun replace(snapshot: Snapshot) {
        save(snapshot.playlist)
        videos(snapshot.videos)
        val id = snapshot.playlist.id
        clearEntries(id)
        entries(snapshot.videos.mapIndexed { i, video -> Entry(id, i, video.id) })
    }

    @Transaction
    open suspend fun change(video: Video, action: Edit, index: Int = 0) {
        ensure(video)
        val updated = edit(ids(), video.id, action, index)
        clearQueue()
        enqueue(updated.mapIndexed { i, id -> Queued(id, i) })
    }

    @Transaction
    open suspend fun complete(video: Video) {
        if (ids().firstOrNull() != video.id) return
        save(Progress(video.id, 0, true))
        change(video, Edit.REMOVE)
    }
}

@Database(entities = [Playlist::class, Video::class, Entry::class, Progress::class, Queued::class, EpisodeDetails::class],
    version = 2, exportSchema = false)
abstract class Store : RoomDatabase() {
    abstract fun library(): Library
}

class Refresh(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as ListenApp
        for (id in app.library.subscriptions()) {
            try {
                app.refresh(id)
            } catch (_: Exception) {
                return Result.retry()
            }
        }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<Refresh>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("playlists", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
