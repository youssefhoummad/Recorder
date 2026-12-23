package app.recorder.audio

import android.content.Context
import android.os.Environment
import app.recorder.R
import app.recorder.domain.AudioFormat
import app.recorder.domain.Formatters
import app.recorder.domain.Recording
import app.recorder.domain.RecordingRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import javax.inject.Inject
import javax.inject.Singleton

/** Session files for one recording: raw PCM + a small metadata file + bookmark positions. */
class Session(val pcm: File) {
    val meta = File(pcm.path.removeSuffix(".pcm") + ".meta")
    val bookmarks = File(pcm.path.removeSuffix(".pcm") + ".bm")
    fun deleteAll() { pcm.delete(); meta.delete(); bookmarks.delete() }
}

@Singleton
class RecordingFinalizer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: RecordingRepository,
    private val holder: RecorderStateHolder,
    private val settingsRepo: app.recorder.data.SettingsRepository,
) {
    val pendingDir: File get() = File(context.filesDir, "pending").apply { mkdirs() }

    /** App-specific storage, no storage permissions needed. */
    val recordingsDir: File
        get() = (context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir)
            .let { File(it, "Recordings") }.apply { mkdirs() }

    fun newSession(): Session = Session(File(pendingDir, "rec_${System.currentTimeMillis()}.pcm"))

    fun writeMeta(s: Session, cfg: RecConfig, format: AudioFormat, kbps: Int, startedAt: Long) {
        val p = Properties()
        p["rate"] = cfg.sampleRate.toString(); p["channels"] = cfg.channels.toString()
        p["format"] = format.name; p["kbps"] = kbps.toString(); p["startedAt"] = startedAt.toString()
        s.meta.outputStream().use { p.store(it, null) }
    }

    fun appendBookmark(s: Session, ms: Long) { s.bookmarks.appendText("$ms\n") }

    /** Encodes the session to its final file and registers it. Keeps the PCM if anything fails. */
    suspend fun finalize(s: Session, onProgress: (Float) -> Unit = {}): Long? = withContext(Dispatchers.IO) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        if (!s.pcm.exists() || s.pcm.length() < 2) { s.deleteAll(); return@withContext null }
        val p = Properties()
        if (s.meta.exists()) s.meta.inputStream().use { p.load(it) }
        val rate = p.getProperty("rate", "44100").toInt()
        val ch = p.getProperty("channels", "1").toInt()
        val kbps = p.getProperty("kbps", "128").toInt()
        val wanted = runCatching { AudioFormat.valueOf(p.getProperty("format", "M4A")) }.getOrDefault(AudioFormat.M4A)
        val startedAt = p.getProperty("startedAt")?.toLongOrNull() ?: s.pcm.lastModified()
        val durationMs = s.pcm.length() / (2L * ch) * 1000 / rate

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startedAt))
        val tmpOut = File(recordingsDir, "rec_$stamp.tmp")
        val written = AudioEncoder.encode(s.pcm, tmpOut, wanted, rate, ch, kbps, onProgress)
        var out = File(recordingsDir, "rec_$stamp.${written.ext}")
        var n = 1
        while (out.exists()) out = File(recordingsDir, "rec_${stamp}_${n++}.${written.ext}")
        // renameTo can fail on some file systems; fall back to a real copy so
        // the recording is never registered at a path that does not exist.
        if (!tmpOut.renameTo(out)) { tmpOut.copyTo(out, overwrite = true); tmpOut.delete() }

        val marks = if (s.bookmarks.exists()) s.bookmarks.readLines().mapNotNull { it.trim().toLongOrNull() } else emptyList()
        val settings = settingsRepo.current()
        val naming = settings.namingStyle
        val nameNum = if (naming == app.recorder.domain.NamingStyle.COUNTER) settingsRepo.nextNameCounter() else 0
        val id = repo.insert(
            Recording(
                id = 0, title = Formatters.titleFor(context.getString(R.string.title_prefix), naming, startedAt, nameNum),
                path = out.path, durationMs = durationMs, sizeBytes = out.length(), format = written.name,
                createdAt = startedAt, favorite = false, deletedAt = null,
            ),
            marks,
        )
        s.deleteAll()
        // "Ask for a name after each recording" must also work when the app is not on
        // screen (stopped from the notification): the prompt waits here for the UI
        // instead of riding on an event that would be dropped.
        if (settings.askName) holder.requestName(id)
        runCatching { exportCopy(out, written.name) }
        id
    }

    /** Copies the finished file into the folder the user picked in Settings, if any. Failure never loses the recording. */
    private suspend fun exportCopy(file: File, format: String) {
        val tree = settingsRepo.current().saveTreeUri
        if (tree.isEmpty()) return
        val mime = when (format) { "WAV" -> "audio/wav"; "OPUS" -> "audio/ogg"; else -> "audio/mp4" }
        FolderExport.copy(context, android.net.Uri.parse(tree), file, mime)
    }

    /** Deletes temp files a crash left behind: unfinished encodes and decode caches.
     *  Call at app start only, before any recording or editing can be running. */
    suspend fun cleanupStale(): Unit = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val hourAgo = now - 60L * 60 * 1000
        recordingsDir.listFiles { f -> f.extension == "tmp" && f.lastModified() < hourAgo }?.forEach { it.delete() }
        // Editor and filter scratch files (decoded PCM, staged encodes) are transient;
        // six hours is far longer than any edit, so nothing live is ever removed.
        val scratchCutoff = now - 6L * 60 * 60 * 1000
        context.cacheDir?.listFiles { f ->
            (f.name.startsWith("edit_") || f.name.startsWith("fx_")) && f.lastModified() < scratchCutoff
        }?.forEach { it.delete() }
        // Waveform caches are keyed by size+mtime, so every edit orphans the old entry.
        val weekAgo = now - 7L * 24 * 60 * 60 * 1000
        context.cacheDir?.listFiles { f -> f.name.startsWith("wf_") && f.lastModified() < weekAgo }?.forEach { it.delete() }
    }

    /** Finds PCM sessions left by a crash or killed process and encodes them. Call at app start only. */
    suspend fun recoverOrphans(): Int = withContext(Dispatchers.IO) {
        val orphans = pendingDir.listFiles { f -> f.extension == "pcm" && f.lastModified() < System.currentTimeMillis() - 15_000 }?.toList().orEmpty()
        var recovered = 0
        for (f in orphans) {
            runCatching { finalize(Session(f)) }.onSuccess { if (it != null) recovered++ }
        }
        if (recovered > 0) holder.emit(RecEvent.Recovered)
        recovered
    }
}
