package app.recorder.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "recordings")
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val path: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val format: String,
    val createdAt: Long,
    val favorite: Boolean = false,
    val deletedAt: Long? = null,
)

@Entity(
    tableName = "bookmarks",
    foreignKeys = [ForeignKey(RecordingEntity::class, ["id"], ["recordingId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("recordingId")],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val recordingId: Long,
    val positionMs: Long,
    val label: String,
)

@Dao
interface RecordingDao {
    @Query("SELECT * FROM recordings WHERE deletedAt IS NULL")
    fun observeActive(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    fun observeTrashed(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings WHERE deletedAt IS NOT NULL AND deletedAt < :cutoff")
    suspend fun expired(cutoff: Long): List<RecordingEntity>

    @Query("SELECT * FROM recordings WHERE id IN (:ids)")
    suspend fun getAll(ids: List<Long>): List<RecordingEntity>

    @Query("DELETE FROM recordings WHERE id IN (:ids)")
    suspend fun deleteAll(ids: List<Long>)

    @Query("SELECT * FROM recordings WHERE id = :id")
    fun observe(id: Long): Flow<RecordingEntity?>

    @Query("SELECT * FROM recordings WHERE id = :id")
    suspend fun get(id: Long): RecordingEntity?

    @Insert
    suspend fun insert(e: RecordingEntity): Long

    @Query("UPDATE recordings SET title = :title WHERE id = :id")
    suspend fun rename(id: Long, title: String)

    @Query("UPDATE recordings SET path = :path, durationMs = :dur, sizeBytes = :size, format = :fmt WHERE id = :id")
    suspend fun updateFile(id: Long, path: String, dur: Long, size: Long, fmt: String)

    @Query("UPDATE recordings SET favorite = :fav WHERE id = :id")
    suspend fun setFavorite(id: Long, fav: Boolean)

    @Query("UPDATE recordings SET deletedAt = :now WHERE id IN (:ids)")
    suspend fun softDelete(ids: List<Long>, now: Long)

    @Query("UPDATE recordings SET deletedAt = NULL WHERE id IN (:ids)")
    suspend fun restore(ids: List<Long>)

    @Query("SELECT * FROM bookmarks WHERE recordingId = :id ORDER BY positionMs")
    fun observeBookmarks(id: Long): Flow<List<BookmarkEntity>>

    @Insert
    suspend fun insertBookmarks(items: List<BookmarkEntity>)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteBookmark(id: Long)

    @Transaction
    suspend fun insertWithBookmarks(e: RecordingEntity, positions: List<Long>, labelFor: (Int) -> String): Long {
        val id = insert(e)
        if (positions.isNotEmpty()) {
            insertBookmarks(positions.mapIndexed { i, p -> BookmarkEntity(recordingId = id, positionMs = p, label = labelFor(i + 1)) })
        }
        return id
    }
}

@Database(entities = [RecordingEntity::class, BookmarkEntity::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun recordingDao(): RecordingDao
}
