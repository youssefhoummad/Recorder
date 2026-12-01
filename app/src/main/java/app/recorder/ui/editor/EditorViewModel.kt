package app.recorder.ui.editor

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.recorder.audio.AudioEncoder
import app.recorder.audio.PcmDecoder
import app.recorder.audio.PcmInfo
import app.recorder.audio.RecordingFinalizer
import app.recorder.data.SettingsRepository
import app.recorder.domain.*
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class EditorUi(
    val loading: Boolean = true,
    val progress: Float = 0f,
    val saving: Boolean = false,
    val error: String? = null,
    val peaks: FloatArray = FloatArray(0),
    val info: PcmInfo? = null,
    val segments: List<Seg> = emptyList(),
    /** Trim handles and cursor as fractions 0..1 of the original timeline. */
    val startFrac: Float = 0f,
    val endFrac: Float = 1f,
    val cursorFrac: Float = 0f,
    val canUndo: Boolean = false,
    val playing: Boolean = false,
    val savedId: Long? = null,
    val done: Boolean = false,
)

@HiltViewModel
class EditorViewModel @Inject constructor(
    handle: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repo: RecordingRepository,
    private val finalizer: RecordingFinalizer,
    private val settingsRepo: SettingsRepository,
) : ViewModel() {
    private val id: Long = checkNotNull(handle.get<Long>("id"))
    private val _ui = MutableStateFlow(EditorUi())
    val ui: StateFlow<EditorUi> = _ui.asStateFlow()
    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    private val pcm = File(context.cacheDir, "edit_$id.pcm")
    private var source: Recording? = null
    private val undo = ArrayDeque<List<Seg>>()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val r = repo.get(id) ?: throw IllegalStateException("Recording not found")
                source = r; _title.value = r.title
                val info = PcmDecoder.decode(File(r.path), pcm) { p -> _ui.update { it.copy(progress = p) } }
                val peaks = PcmDecoder.peaks(pcm, info, BARS)
                _ui.update { it.copy(loading = false, peaks = peaks, info = info, segments = SegmentOps.whole(info.frames)) }
            } catch (t: Throwable) {
                _ui.update { it.copy(loading = false, error = t.message ?: t.javaClass.simpleName) }
            }
        }
    }

    private fun frames() = _ui.value.info?.frames ?: 0L
    private fun frame(f: Float) = (frames() * f).toLong().coerceIn(0, frames())

    fun setStart(f: Float) = _ui.update { it.copy(startFrac = f.coerceIn(0f, it.endFrac - 0.005f)) }
    fun setEnd(f: Float) = _ui.update { it.copy(endFrac = f.coerceIn(it.startFrac + 0.005f, 1f)) }
    fun setCursor(f: Float) = _ui.update { it.copy(cursorFrac = f.coerceIn(0f, 1f)) }

    private var player: android.media.MediaPlayer? = null
    private var ticker: kotlinx.coroutines.Job? = null

    /** Plays the original file from the cursor; while playing the cursor follows the position. */
    fun togglePlay() {
        val u = _ui.value; if (u.info == null) return
        val r = source ?: return
        player?.let { p ->
            if (p.isPlaying) { p.pause(); ticker?.cancel(); _ui.update { it.copy(playing = false) } }
            else { p.start(); startTicker(); _ui.update { it.copy(playing = true) } }
            return
        }
        try {
            val atFrac = u.cursorFrac
            val mp = android.media.MediaPlayer()
            mp.setDataSource(r.path)
            mp.setOnPreparedListener { p ->
                val dur = p.duration.coerceAtLeast(1)
                p.seekTo((atFrac * dur).toInt().coerceIn(0, dur - 1))
                p.start()
                _ui.update { it.copy(playing = true) }
                startTicker()
            }
            mp.setOnCompletionListener {
                ticker?.cancel()
                _ui.update { it.copy(playing = false, cursorFrac = 1f) }
            }
            player = mp
            mp.prepareAsync()
        } catch (t: Throwable) {
            _ui.update { it.copy(playing = false, error = t.message ?: t.javaClass.simpleName) }
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (true) {
                val p = player ?: break
                val dur = p.duration
                if (dur > 0) _ui.update { it.copy(cursorFrac = (p.currentPosition.toFloat() / dur).coerceIn(0f, 1f)) }
                kotlinx.coroutines.delay(100)
            }
        }
    }

    /** Moves the cursor (and the playback position, if playing) by deltaMs. */
    fun skip(deltaMs: Long) {
        val u = _ui.value; val info = u.info ?: return
        val total = info.frames * 1000 / info.sampleRate
        if (total <= 0) return
        val next = ((u.cursorFrac * total).toLong() + deltaMs).coerceIn(0, total)
        _ui.update { it.copy(cursorFrac = next.toFloat() / total) }
        player?.let { p -> runCatching { p.seekTo(next.coerceIn(0L, p.duration.toLong()).toInt()) } }
    }

    private fun apply(next: List<Seg>, normalize: Boolean = true) {
        undo.addLast(_ui.value.segments)
        _ui.update { it.copy(segments = if (normalize) SegmentOps.normalized(next) else next, canUndo = true) }
    }

    fun trimToSelection() {
        val u = _ui.value
        apply(SegmentOps.trim(u.segments, frame(u.startFrac), frame(u.endFrac)))
        _ui.update { it.copy(startFrac = 0f, endFrac = 1f) }
    }
    // Split must keep the new boundary: normalizing would merge the two kept halves
    // right back together and the split would look (and be) a no-op.
    fun splitAtCursor() { val u = _ui.value; apply(SegmentOps.split(u.segments, frame(u.cursorFrac)), normalize = false) }
    fun toggleAtCursor() { val u = _ui.value; apply(SegmentOps.toggleAt(u.segments, frame(u.cursorFrac))) }
    fun undo() {
        val prev = undo.removeLastOrNull() ?: return
        _ui.update { it.copy(segments = prev, canUndo = undo.isNotEmpty()) }
    }

    fun keptMs(): Long {
        val i = _ui.value.info ?: return 0
        return SegmentOps.keptFrames(_ui.value.segments) * 1000 / i.sampleRate
    }

    /** Encodes the kept pieces off the main thread. overwrite=true replaces the original file, otherwise a new library entry is added. */
    fun save(overwrite: Boolean) {
        val u = _ui.value; val info = u.info ?: return; val r = source ?: return
        if (u.saving) return
        _ui.update { it.copy(saving = true, progress = 0f, error = null) }
        viewModelScope.launch(Dispatchers.IO) {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            val tmpPcm = File(context.cacheDir, "edit_out_$id.pcm")
            try {
                val ranges = u.segments.filter { it.keep && it.length > 0 }.map { it.start until it.end }
                require(ranges.isNotEmpty()) { "Nothing left to save" }
                PcmDecoder.concat(pcm, tmpPcm, info, ranges)
                val settings = settingsRepo.current()
                val fmt = if (r.format == "WAV") AudioFormat.WAV else AudioFormat.M4A
                val stamp = System.currentTimeMillis()
                val tmpOut = File(finalizer.recordingsDir, "edit_$stamp.tmp")
                val written = AudioEncoder.encode(tmpPcm, tmpOut, fmt, info.sampleRate, info.channels, settings.bitrateKbps) { p ->
                    _ui.update { it.copy(progress = p) }
                }
                val out = File(finalizer.recordingsDir, "rec_edit_$stamp.${written.ext}")
                if (!tmpOut.renameTo(out)) { tmpOut.copyTo(out, overwrite = true); tmpOut.delete() }
                val durMs = SegmentOps.keptFrames(u.segments) * 1000 / info.sampleRate
                if (overwrite) {
                    val old = File(r.path)
                    repo.updateFile(r.id, out.path, durMs, out.length(), written.name)
                    if (old.path != out.path) old.delete()
                    _ui.update { it.copy(saving = false, savedId = r.id, done = true) }
                } else {
                    val newId = repo.insert(
                        r.copy(id = 0, title = r.title + " (" + context.getString(app.recorder.R.string.edited) + ")",
                            path = out.path, durationMs = durMs, sizeBytes = out.length(), format = written.name,
                            createdAt = stamp, deletedAt = null),
                        emptyList(),
                    )
                    _ui.update { it.copy(saving = false, savedId = newId, done = true) }
                }
            } catch (t: Throwable) {
                _ui.update { it.copy(saving = false, error = t.message ?: t.javaClass.simpleName) }
            } finally { tmpPcm.delete() }
        }
    }

    override fun onCleared() { pcm.delete(); ticker?.cancel(); player?.release(); player = null }

    companion object { const val BARS = 200 }
}
