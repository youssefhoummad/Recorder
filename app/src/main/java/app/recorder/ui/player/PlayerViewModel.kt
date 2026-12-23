package app.recorder.ui.player

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.recorder.audio.WaveformExtractor
import app.recorder.domain.*
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class PlayerUi(
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val loop: Boolean = false,
    val skipSilence: Boolean = false,
    val peaks: FloatArray = FloatArray(0),
    val loadingWaveform: Boolean = true,
    val fileMissing: Boolean = false,
)

@HiltViewModel
class PlayerViewModel @Inject constructor(
    handle: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repo: RecordingRepository,
    private val waveforms: WaveformExtractor,
    private val softDelete: SoftDeleteRecordingsUseCase,
) : ViewModel() {
    val id: Long = checkNotNull(handle.get<Long>("id"))

    private val player: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    val recording: StateFlow<Recording?> = repo.observe(id).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val bookmarks: StateFlow<List<Bookmark>> =
        repo.observeBookmarks(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui.asStateFlow()

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { _ui.update { it.copy(isPlaying = isPlaying) } }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) _ui.update { it.copy(durationMs = player.duration.coerceAtLeast(0)) }
                if (state == Player.STATE_ENDED) { player.pause(); player.seekTo(0); _ui.update { it.copy(isPlaying = false, positionMs = 0) } }
            }
        })
        viewModelScope.launch {
            val r = repo.get(id)
            if (r == null) { _ui.update { it.copy(loadingWaveform = false) }; return@launch }
            val f = File(r.path)
            if (!f.exists()) { _ui.update { it.copy(fileMissing = true, loadingWaveform = false) }; return@launch }
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
            player.prepare()
            _ui.update { it.copy(durationMs = r.durationMs) }
            val peaks = waveforms.peaks(r.id, f, r.durationMs)
            _ui.update { it.copy(peaks = peaks, loadingWaveform = false) }
        }
        viewModelScope.launch {
            while (true) {
                if (player.isPlaying) _ui.update { it.copy(positionMs = player.currentPosition) }
                // 20 Hz only while audio is actually moving; a paused player needs nothing.
                delay(if (player.isPlaying) 50 else 250)
            }
        }
    }

    fun togglePlay() { if (player.isPlaying) player.pause() else player.play() }
    fun seekToFraction(f: Float) {
        val d = _ui.value.durationMs
        val pos = (d * f).toLong()
        player.seekTo(pos); _ui.update { it.copy(positionMs = pos) }
    }
    fun seekToMs(ms: Long) { player.seekTo(ms); _ui.update { it.copy(positionMs = ms) } }
    fun skip(deltaMs: Long) = seekToMs((player.currentPosition + deltaMs).coerceIn(0, _ui.value.durationMs))
    fun setSpeed(s: Float) { player.playbackParameters = PlaybackParameters(s); _ui.update { it.copy(speed = s) } }
    fun setLoop(on: Boolean) { player.repeatMode = if (on) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF; _ui.update { it.copy(loop = on) } }
    fun setSkipSilence(on: Boolean) { player.skipSilenceEnabled = on; _ui.update { it.copy(skipSilence = on) } }

    fun addBookmarkHere() {
        viewModelScope.launch {
            val pos = player.currentPosition
            repo.addBookmark(id, pos, "#" + (bookmarks.value.size + 1))
        }
    }
    fun deleteBookmark(b: Bookmark) { viewModelScope.launch { repo.deleteBookmark(b.id) } }
    fun rename(title: String) { viewModelScope.launch { if (title.isNotBlank()) repo.rename(id, title.trim()) } }
    fun toggleFavorite() { viewModelScope.launch { recording.value?.let { repo.setFavorite(id, !it.favorite) } } }
    fun delete() { viewModelScope.launch { softDelete(listOf(id)) } }
    fun pause() { player.pause() }

    override fun onCleared() { player.release() }
}
