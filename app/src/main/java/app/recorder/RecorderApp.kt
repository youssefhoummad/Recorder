package app.recorder

import android.app.Application
import app.recorder.audio.RecordingFinalizer
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class RecorderApp : Application() {
    @Inject lateinit var finalizer: RecordingFinalizer
    @Inject lateinit var repo: app.recorder.domain.RecordingRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        // Anything left in the pending folder at process start belongs to a crashed session.
        scope.launch { runCatching { finalizer.recoverOrphans() } }
        // Unfinished encodes and decode caches from a crash or an old edit.
        scope.launch { runCatching { finalizer.cleanupStale() } }
        // Trash auto-purge: anything deleted more than 30 days ago goes for good.
        scope.launch { runCatching { repo.purgeTrashedBefore(System.currentTimeMillis() - 30L * 24 * 3600 * 1000) } }
    }
}
