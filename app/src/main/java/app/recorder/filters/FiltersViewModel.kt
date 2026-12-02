package app.recorder.filters

import android.content.Context
import android.media.AudioTrack
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.recorder.R
import app.recorder.audio.AudioEncoder
import app.recorder.audio.PcmDecoder
import app.recorder.audio.PcmInfo
import app.recorder.audio.RecordingFinalizer
import app.recorder.data.SettingsRepository
import app.recorder.domain.AudioFormat
import app.recorder.domain.Recording
import app.recorder.domain.RecordingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class FiltersUi(
    val recordings: List<Recording> = emptyList(),
    val loadingList: Boolean = true,
    val selected: Recording? = null,
    val preparing: Boolean = false,
    val info: PcmInfo? = null,
    /** Pitch shift in semitones, -6..+6; 0 = off. */
    val semitones: Int = 0,
    /** Echo amount 0..1; 0 = off. */
    val echo: Float = 0f,
    /** Noise cleaning strength 0..1; 0 = off. */
    val noise: Float = 0f,
    val previewPlaying: Boolean = false,
    /** Which clip is playing (or would play next): true = filtered, false = original. */
    val previewFiltered: Boolean = true,
    val previewBusy: Boolean = false,
    val saving: Boolean = false,
    val progress: Float = 0f,
    val error: String? = null,
    val savedId: Long? = null,
    val done: Boolean = false,
) {
    val settings get() = FilterSettings(semitones, echo, noise)
    val canSave get() = info != null && !preparing && !saving && !previewBusy && !settings.isIdentity
}

@HiltViewModel
class FiltersViewModel @Inject constructor(
    handle: androidx.lifecycle.SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repo: RecordingRepository,
    private val finalizer: RecordingFinalizer,
    private val settingsRepo: SettingsRepository,
) : ViewModel() {

    private val startId: Long? = handle.get<Long>("id")
    private val _ui = MutableStateFlow(FiltersUi())
    val ui: StateFlow<FiltersUi> = _ui.asStateFlow()

    private var pcm: File? = null
    private var previewPcm: File? = null
    private var originalClip: ByteArray? = null
    private var filteredClip: ByteArray? = null
    private var track: AudioTrack? = null

    init {
        viewModelScope.launch {
            repo.observeActive().collect { list ->
                _ui.update { it.copy(recordings = list, loadingList = false) }
                if (_ui.value.selected == null) (list.firstOrNull { it.id == startId } ?: list.maxByOrNull { it.createdAt })?.let { r -> select(r.id) }
            }
        }
    }

    fun select(id: Long) {
        val current = _ui.value
        if (current.selected?.id == id || current.preparing) return
        val r = current.recordings.firstOrNull { it.id == id } ?: return
        stopTrack()
        originalClip = null; filteredClip = null
        _ui.update { it.copy(selected = r, preparing = true, info = null, previewBusy = false, error = null) }
        viewModelScope.launch(Dispatchers.IO) {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try {
                pcm?.delete()
                val f = File(context.cacheDir, "fx_$id.pcm")
                val info = PcmDecoder.decode(File(r.path), f) { p -> _ui.update { it.copy(progress = p) } }
                pcm = f
                _ui.update { it.copy(preparing = false, info = info) }
            } catch (t: Throwable) {
                _ui.update { it.copy(preparing = false, error = t.message ?: t.javaClass.simpleName) }
            }
        }
    }

    fun setSemitones(v: Int) {
        filteredClip = null
        _ui.update { it.copy(semitones = v.coerceIn(-6, 6)) }
    }

    fun setEcho(v: Float) {
        filteredClip = null
        _ui.update { it.copy(echo = v.coerceIn(0f, 1f)) }
    }

    fun setNoise(v: Float) {
        filteredClip = null
        _ui.update { it.copy(noise = v.coerceIn(0f, 1f)) }
    }

    /** Plays (or stops, if tapped again) the original or the filtered preview clip. */
    fun preview(filtered: Boolean) {
        val u = _ui.value
        val info = u.info ?: return
        if (u.preparing || u.previewBusy || u.saving) return
        if (u.previewPlaying && u.previewFiltered == filtered) { stopPreview(); return }
        stopTrack()
        _ui.update { it.copy(previewFiltered = filtered, previewBusy = true, error = null) }
        viewModelScope.launch(Dispatchers.IO) {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try {
                val bytes = if (filtered) loadFiltered(info) else loadOriginal(info)
                withContext(Dispatchers.Main) { startTrack(bytes, info, filtered) }
            } catch (t: Throwable) {
                _ui.update { it.copy(previewBusy = false, error = t.message ?: t.javaClass.simpleName) }
            }
        }
    }

    fun stopPreview() {
        stopTrack()
        _ui.update { it.copy(previewPlaying = false) }
    }

    private fun previewFrames(info: PcmInfo) =
        minOf(info.frames, info.sampleRate.toLong() * PREVIEW_SECONDS)

    private fun loadOriginal(info: PcmInfo): ByteArray {
        originalClip?.let { return it }
        val f = pcm ?: throw IllegalStateException("no pcm")
        val bytes = ByteArray((previewFrames(info) * 2 * info.channels).toInt())
        java.io.RandomAccessFile(f, "r").use { raf ->
            var off = 0
            while (off < bytes.size) {
                val n = raf.read(bytes, off, bytes.size - off)
                if (n <= 0) break
                off += n
            }
        }
        originalClip = bytes
        return bytes
    }

    private fun loadFiltered(info: PcmInfo): ByteArray {
        filteredClip?.let { return it }
        val src = pcm ?: throw IllegalStateException("no pcm")
        previewPcm?.delete()
        val out = File(context.cacheDir, "fx_preview_${_ui.value.selected?.id ?: 0}.pcm")
        val frames = FilterPipeline.render(src, out, info, _ui.value.settings, previewFrames(info)) { p ->
            _ui.update { it.copy(progress = p) }
        }
        previewPcm = out
        val bytes = out.readBytes()
        if (bytes.size.toLong() != frames * 2 * info.channels) throw IllegalStateException("preview size mismatch")
        filteredClip = bytes
        return bytes
    }

    private fun startTrack(bytes: ByteArray, info: PcmInfo, filtered: Boolean) {
        val chMask = if (info.channels == 1) android.media.AudioFormat.CHANNEL_OUT_MONO
        else android.media.AudioFormat.CHANNEL_OUT_STEREO
        val t = AudioTrack(
            android.media.AudioManager.STREAM_MUSIC, info.sampleRate, chMask,
            android.media.AudioFormat.ENCODING_PCM_16BIT, bytes.size, AudioTrack.MODE_STATIC,
        )
        t.write(bytes, 0, bytes.size)
        // End-of-buffer markers can be dropped; mark one frame early.
        t.notificationMarkerPosition = (bytes.size / (2 * info.channels) - 1).coerceAtLeast(1)
        t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(track: AudioTrack?) {
                viewModelScope.launch(Dispatchers.Main) { stopPreview() }
            }
            override fun onPeriodicNotification(track: AudioTrack?) {}
        })
        track = t
        t.play()
        _ui.update { it.copy(previewBusy = false, previewPlaying = true, previewFiltered = filtered) }
    }

    private fun stopTrack() {
        track?.let { t ->
            runCatching { t.setPlaybackPositionUpdateListener(null) }
            runCatching { t.stop() }
            runCatching { t.release() }
        }
        track = null
        if (_ui.value.previewPlaying) _ui.update { it.copy(previewPlaying = false) }
    }

    /** Non-destructive: renders the whole recording and saves it as a new copy. */
    fun save() {
        val u = _ui.value
        val info = u.info ?: return
        val r = u.selected ?: return
        if (!u.canSave) return
        stopTrack()
        _ui.update { it.copy(saving = true, progress = 0f, error = null) }
        viewModelScope.launch(Dispatchers.IO) {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            val tmpPcm = File(context.cacheDir, "fx_out_${r.id}.pcm")
            try {
                val src = pcm ?: throw IllegalStateException("no pcm")
                val outFrames = FilterPipeline.render(src, tmpPcm, info, u.settings) { p ->
                    _ui.update { it.copy(progress = p * 0.7f) }
                }
                val appSettings = settingsRepo.current()
                val fmt = if (r.format == "WAV") AudioFormat.WAV else AudioFormat.M4A
                val stamp = System.currentTimeMillis()
                val tmpOut = File(finalizer.recordingsDir, "fx_$stamp.tmp")
                val written = AudioEncoder.encode(tmpPcm, tmpOut, fmt, info.sampleRate, info.channels, appSettings.bitrateKbps) { p ->
                    _ui.update { it.copy(progress = 0.7f + p * 0.3f) }
                }
                val out = File(finalizer.recordingsDir, "rec_fx_$stamp.${written.ext}")
                if (!tmpOut.renameTo(out)) { tmpOut.copyTo(out, overwrite = true); tmpOut.delete() }
                val durMs = outFrames * 1000 / info.sampleRate
                val newId = repo.insert(
                    r.copy(
                        id = 0, title = r.title + " (" + context.getString(R.string.filtered) + ")",
                        path = out.path, durationMs = durMs, sizeBytes = out.length(), format = written.name,
                        createdAt = stamp, deletedAt = null,
                    ),
                    emptyList(),
                )
                _ui.update { it.copy(saving = false, savedId = newId, done = true) }
            } catch (t: Throwable) {
                _ui.update { it.copy(saving = false, error = t.message ?: t.javaClass.simpleName) }
            } finally {
                tmpPcm.delete()
            }
        }
    }

    override fun onCleared() {
        stopTrack()
        pcm?.delete(); pcm = null
        previewPcm?.delete(); previewPcm = null
    }

    companion object { const val PREVIEW_SECONDS = 15 }
}
