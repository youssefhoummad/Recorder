package app.recorder.domain

/** A saved recording as the UI sees it. */
data class Recording(
    val id: Long,
    val title: String,
    val path: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val format: String,
    val createdAt: Long,
    val favorite: Boolean,
    val deletedAt: Long?,
)

data class Bookmark(val id: Long, val recordingId: Long, val positionMs: Long, val label: String)

enum class SortOrder { DATE, NAME, DURATION }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class AudioFormat(val ext: String) { M4A("m4a"), OPUS("ogg"), WAV("wav") }

enum class NoiseLevel { OFF, LOW, MEDIUM, HIGH }

enum class NamingStyle { DATE_TIME, WEEKDAY_TIME, COUNTER }

/** User settings. Stage 1 uses the defaults and the noise suppression toggle; the Settings screen edits the rest. */
data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val format: AudioFormat = AudioFormat.M4A,
    val bitrateKbps: Int = 128,
    val sampleRate: Int = 44100,
    val stereo: Boolean = false,
    val noiseSuppression: Boolean = true,
    val noiseLevel: NoiseLevel = NoiseLevel.MEDIUM,
    val autoGain: Boolean = false,
    val onboardingDone: Boolean = false,
    /** Persisted SAF tree URI of the folder finished recordings are copied to; empty = app storage only. */
    val saveTreeUri: String = "",
    /** Ask for a name after each recording instead of auto-naming. */
    val askName: Boolean = false,
    /** App-wide accent, one of Accent.ALL (red by default). */
    val accent: String = "red",
    /** Chosen launcher icon variant: red, navy, black or white. */
    val appIcon: String = "red",
    /** Automatic naming scheme for finished recordings. */
    val namingStyle: NamingStyle = NamingStyle.DATE_TIME,
)

interface RecordingRepository {
    fun observeActive(): kotlinx.coroutines.flow.Flow<List<Recording>>
    fun observe(id: Long): kotlinx.coroutines.flow.Flow<Recording?>
    fun observeBookmarks(recordingId: Long): kotlinx.coroutines.flow.Flow<List<Bookmark>>
    suspend fun insert(recording: Recording, bookmarkPositionsMs: List<Long>): Long
    suspend fun rename(id: Long, title: String)
    suspend fun setFavorite(id: Long, favorite: Boolean)
    suspend fun softDelete(ids: List<Long>, now: Long)
    suspend fun restore(ids: List<Long>)
    suspend fun addBookmark(recordingId: Long, positionMs: Long, label: String)
    suspend fun deleteBookmark(id: Long)
    suspend fun get(id: Long): Recording?
    suspend fun updateFile(id: Long, path: String, durationMs: Long, sizeBytes: Long, format: String)
    fun observeTrashed(): kotlinx.coroutines.flow.Flow<List<Recording>>
    /** Removes rows and audio files permanently. */
    suspend fun deleteForever(ids: List<Long>)
    /** Permanently removes items trashed before [cutoff]; returns how many. */
    suspend fun purgeTrashedBefore(cutoff: Long): Int
}
