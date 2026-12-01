package app.recorder.ui.record

import android.content.Context
import androidx.lifecycle.ViewModel
import app.recorder.audio.RecState
import app.recorder.audio.RecorderControl
import app.recorder.audio.RecorderStateHolder
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class RecordViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    holder: RecorderStateHolder,
) : ViewModel() {
    val state: StateFlow<RecState> = holder.state

    fun start() = RecorderControl.send(context, RecorderControl.ACTION_START)
    fun pause() = RecorderControl.send(context, RecorderControl.ACTION_PAUSE)
    fun resume() = RecorderControl.send(context, RecorderControl.ACTION_RESUME)
    fun stop() = RecorderControl.send(context, RecorderControl.ACTION_STOP)
    fun bookmark() = RecorderControl.send(context, RecorderControl.ACTION_BOOKMARK)
}
