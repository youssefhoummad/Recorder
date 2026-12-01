package app.recorder.data

import app.recorder.data.db.BookmarkEntity
import app.recorder.data.db.RecordingDao
import app.recorder.data.db.RecordingEntity
import app.recorder.domain.Bookmark
import app.recorder.domain.Recording
import app.recorder.domain.RecordingRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RecordingRepositoryImpl @Inject constructor(private val dao: RecordingDao) : RecordingRepository {
    override fun observeActive(): Flow<List<Recording>> = dao.observeActive().map { l -> l.map { it.toDomain() } }
    override fun observe(id: Long): Flow<Recording?> = dao.observe(id).map { it?.toDomain() }
    override fun observeBookmarks(recordingId: Long): Flow<List<Bookmark>> =
        dao.observeBookmarks(recordingId).map { l -> l.map { it.toDomain() } }

    override suspend fun insert(recording: Recording, bookmarkPositionsMs: List<Long>): Long =
        dao.insertWithBookmarks(recording.toEntity(), bookmarkPositionsMs) { "#$it" }

    override suspend fun rename(id: Long, title: String) = dao.rename(id, title)
    override suspend fun setFavorite(id: Long, favorite: Boolean) = dao.setFavorite(id, favorite)
    override suspend fun softDelete(ids: List<Long>, now: Long) = dao.softDelete(ids, now)
    override suspend fun restore(ids: List<Long>) = dao.restore(ids)
    override suspend fun addBookmark(recordingId: Long, positionMs: Long, label: String) =
        dao.insertBookmarks(listOf(BookmarkEntity(recordingId = recordingId, positionMs = positionMs, label = label)))
    override suspend fun deleteBookmark(id: Long) = dao.deleteBookmark(id)
    override suspend fun get(id: Long): Recording? = dao.get(id)?.toDomain()
    override suspend fun updateFile(id: Long, path: String, durationMs: Long, sizeBytes: Long, format: String) =
        dao.updateFile(id, path, durationMs, sizeBytes, format)

    override fun observeTrashed(): Flow<List<Recording>> = dao.observeTrashed().map { l -> l.map { it.toDomain() } }

    override suspend fun deleteForever(ids: List<Long>) {
        if (ids.isEmpty()) return
        dao.getAll(ids).forEach { runCatching { java.io.File(it.path).delete() } }
        dao.deleteAll(ids)
    }

    override suspend fun purgeTrashedBefore(cutoff: Long): Int {
        val old = dao.expired(cutoff)
        deleteForever(old.map { it.id })
        return old.size
    }
}

private fun RecordingEntity.toDomain() = Recording(id, title, path, durationMs, sizeBytes, format, createdAt, favorite, deletedAt)
private fun Recording.toEntity() = RecordingEntity(id, title, path, durationMs, sizeBytes, format, createdAt, favorite, deletedAt)
private fun BookmarkEntity.toDomain() = Bookmark(id, recordingId, positionMs, label)
