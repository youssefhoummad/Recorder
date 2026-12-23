package app.recorder.audio

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

enum class Phase { IDLE, RECORDING, PAUSED, SAVING }

data class RecState(
    val phase: Phase = Phase.IDLE,
    val elapsedMs: Long = 0,
    /** Smoothed input level 0..1 for the meter. */
    val level: Float = 0f,
    /** Recent levels, oldest first, for the live waveform. */
    val history: List<Float> = emptyList(),
    val bookmarksMs: List<Long> = emptyList(),
    /** null = noise suppression not requested, true/false = whether a platform effect is really attached. */
    val noiseSuppressionActive: Boolean? = null,
    /** 0..1 while phase == SAVING. */
    val saveProgress: Float = 0f,
)

sealed interface RecEvent {
    data class Saved(val id: Long) : RecEvent
    data object StorageLow : RecEvent
    data object FocusLost : RecEvent
    data object Recovered : RecEvent
    data class Error(val message: String) : RecEvent
}

/** Process-wide bridge between the foreground service (writer) and the UI (reader). */
@Singleton
class RecorderStateHolder @Inject constructor() {
    private val _state = MutableStateFlow(RecState())
    val state: StateFlow<RecState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<RecEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<RecEvent> = _events.asSharedFlow()

    fun update(transform: (RecState) -> RecState) {
        _state.update(transform)
    }
    fun emit(event: RecEvent) { _events.tryEmit(event) }
    fun reset() { _state.value = RecState() }

    private val _pendingRename = MutableStateFlow<Long?>(null)
    /** A saved recording still waiting for the "ask for a name" prompt. Survives the
     *  screen not being open when the recording was stopped, unlike a one-shot event. */
    val pendingRename: StateFlow<Long?> = _pendingRename.asStateFlow()
    fun requestName(id: Long) { _pendingRename.value = id }
    fun clearRequestName() { _pendingRename.value = null }

    fun tick(elapsedMs: Long, rawLevel: Float) {
        _state.update { s ->
            // Fast attack, slow release so the meter looks alive but readable.
            val level = if (rawLevel > s.level) rawLevel else s.level * 0.85f + rawLevel * 0.15f
            val h = (s.history + rawLevel).takeLast(HISTORY)
            s.copy(elapsedMs = elapsedMs, level = level, history = h)
        }
    }

    companion object { const val HISTORY = 72 }
}
