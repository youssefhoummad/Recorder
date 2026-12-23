package app.recorder.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.recorder.MainActivity
import app.recorder.R
import app.recorder.data.SettingsRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Entry points the UI uses to drive the service. */
object RecorderControl {
    const val ACTION_START = "app.recorder.START"
    const val ACTION_PAUSE = "app.recorder.PAUSE"
    const val ACTION_RESUME = "app.recorder.RESUME"
    const val ACTION_STOP = "app.recorder.STOP"
    const val ACTION_BOOKMARK = "app.recorder.BOOKMARK"

    fun send(context: Context, action: String) {
        val i = Intent(context, RecordingService::class.java).setAction(action)
        if (action == ACTION_START) context.startForegroundService(i) else context.startService(i)
    }
}

@AndroidEntryPoint
class RecordingService : Service() {
    @Inject lateinit var holder: RecorderStateHolder
    @Inject lateinit var finalizer: RecordingFinalizer
    @Inject lateinit var settingsRepo: SettingsRepository

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var engine: RecordingEngine? = null
    private var session: Session? = null
    @Volatile private var focusRequest: AudioFocusRequest? = null
    /** True while the mic is being opened; STOP/PAUSE arriving in that window used to be lost. */
    @Volatile private var starting = false
    @Volatile private var stopRequested = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            RecorderControl.ACTION_START -> start()
            RecorderControl.ACTION_PAUSE -> pause(false)
            RecorderControl.ACTION_RESUME -> resume()
            RecorderControl.ACTION_STOP -> stopAndSave()
            RecorderControl.ACTION_BOOKMARK -> bookmark()
            else -> if (!starting && holder.state.value.phase == Phase.IDLE) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start() {
        // A repeated START (widget, tile, notification, a second tap) must not restart
        // capture, and must not relabel a paused session's notification as recording.
        val current = holder.state.value
        if (starting || current.phase != Phase.IDLE) {
            if (current.phase == Phase.RECORDING || current.phase == Phase.PAUSED) {
                enterForeground(current.phase, current.elapsedMs)
            }
            return
        }
        // A foreground service must call startForeground quickly, so do it before anything slow.
        enterForeground(Phase.RECORDING, 0)
        stopRequested = false
        starting = true
        scope.launch {
            try {
                val settings = settingsRepo.current()
                val channels = if (settings.stereo) 2 else 1
                val rate = if (settings.format == app.recorder.domain.AudioFormat.OPUS && settings.sampleRate == 44100) 48000 else settings.sampleRate
                val cfg = RecConfig(rate, channels, settings.noiseSuppression, settings.autoGain)
                val s = finalizer.newSession()
                session = s
                finalizer.writeMeta(s, cfg, settings.format, settings.bitrateKbps, System.currentTimeMillis())
                requestFocus()
                val e = RecordingEngine(
                    cfg, s.pcm,
                    onTick = { ms, lvl -> holder.tick(ms, lvl) },
                    onStorageLow = { holder.emit(RecEvent.StorageLow); scope.launch { stopAndSaveInternal() } },
                    onFatal = { t -> fail(t) },
                )
                e.start()
                engine = e
                holder.reset()
                holder.update {
                    it.copy(
                        phase = Phase.RECORDING,
                        noiseSuppressionActive = if (settings.noiseSuppression) e.noiseSuppressorAttached else null,
                    )
                }
                enterForeground(Phase.RECORDING, 0)
            } catch (t: Throwable) {
                fail(t)
            } finally { starting = false }
            // A STOP that arrived while the mic was still opening is honoured here,
            // instead of being dropped and leaving the recorder running.
            if (stopRequested) { stopRequested = false; stopAndSaveInternal() }
        }
    }

    private fun pause(fromFocusLoss: Boolean) {
        if (starting) return
        // A stray action can start the service with nothing to do; don't linger.
        val e = engine ?: run { if (holder.state.value.phase == Phase.IDLE) stopSelf(); return }
        if (holder.state.value.phase != Phase.RECORDING) return
        e.pause()
        holder.update { it.copy(phase = Phase.PAUSED, level = 0f) }
        if (fromFocusLoss) holder.emit(RecEvent.FocusLost)
        enterForeground(Phase.PAUSED, holder.state.value.elapsedMs)
    }

    private fun resume() {
        if (starting) return
        val e = engine ?: run { if (holder.state.value.phase == Phase.IDLE) stopSelf(); return }
        if (holder.state.value.phase != Phase.PAUSED) return
        requestFocus()
        e.resume()
        holder.update { it.copy(phase = Phase.RECORDING) }
        enterForeground(Phase.RECORDING, holder.state.value.elapsedMs)
    }

    private fun bookmark() {
        if (starting) return
        val s = session ?: run { if (holder.state.value.phase == Phase.IDLE) stopSelf(); return }
        val st = holder.state.value
        if (st.phase == Phase.IDLE || st.phase == Phase.SAVING) return
        finalizer.appendBookmark(s, st.elapsedMs)
        holder.update { it.copy(bookmarksMs = it.bookmarksMs + st.elapsedMs) }
    }

    private fun stopAndSave() { scope.launch { stopAndSaveInternal() } }

    @Synchronized
    private fun beginStop(): Session? {
        val ph = holder.state.value.phase
        if (ph != Phase.RECORDING && ph != Phase.PAUSED) return null
        holder.update { it.copy(phase = Phase.SAVING, level = 0f) }
        return session
    }

    private suspend fun stopAndSaveInternal() {
        // Nothing to stop yet: remember it and let start() run it once the mic is open.
        if (starting) { stopRequested = true; return }
        val s = beginStop() ?: run {
            // IDLE: nothing to save, so go away. SAVING: a second STOP (notification and
            // screen tapped together) must not stop the service under the running save.
            if (holder.state.value.phase == Phase.IDLE) stopSelf()
            return
        }
        enterForeground(Phase.SAVING, holder.state.value.elapsedMs)
        engine?.stop(); engine = null
        abandonFocus()
        try {
            var last = 0f
            val id = finalizer.finalize(s) { p ->
                if (p - last >= 0.01f || p >= 1f) { last = p; holder.update { it.copy(saveProgress = p) } }
            }
            if (id != null) holder.emit(RecEvent.Saved(id))
        } catch (t: Throwable) {
            // PCM stays on disk and is recovered next launch.
            holder.emit(RecEvent.Error(t.message ?: t.javaClass.simpleName))
        }
        session = null
        holder.reset()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun fail(t: Throwable) {
        holder.emit(RecEvent.Error(t.message ?: t.javaClass.simpleName))
        val s = session
        engine?.stop(); engine = null
        abandonFocus()
        // Keep whatever was captured: encode it if there is any audio.
        scope.launch {
            if (s != null) runCatching { finalizer.finalize(s) }.getOrNull()?.let { holder.emit(RecEvent.Saved(it)) }
            session = null
            holder.reset()
            ServiceCompat.stopForeground(this@RecordingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    // ----- audio focus: another app (call, voice assistant) taking the mic pauses us -----
    private fun requestFocus() {
        // Re-requesting while we still hold a request would steal focus from
        // OURSELVES: the new request pushes the old one off the top of the
        // focus stack, and the old listener then fires LOSS_TRANSIENT, which
        // paused us right after a manual resume with a bogus "another app is
        // using the mic" message. One request per recording session.
        if (focusRequest != null) return
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    // Focus is gone for good (a call took it): drop our request so that
                    // resuming asks for it again, otherwise we never hear about the next
                    // call and would record straight over it.
                    AudioManager.AUDIOFOCUS_LOSS -> { abandonFocus(); pause(true) }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause(true)
                }
            }.build()
        focusRequest = req
        am.requestAudioFocus(req)
    }

    private fun abandonFocus() {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        focusRequest?.let { am.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    // ----- notification -----
    private fun enterForeground(phase: Phase, elapsedMs: Long) {
        ensureChannel()
        val n = buildNotification(phase, elapsedMs)
        ServiceCompat.startForeground(this, NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    private fun buildNotification(phase: Phase, elapsedMs: Long): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun action(label: Int, act: String, code: Int) = NotificationCompat.Action.Builder(
            0, getString(label),
            PendingIntent.getService(this, code, Intent(this, RecordingService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE),
        ).build()
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        when (phase) {
            Phase.RECORDING -> b.setContentTitle(getString(R.string.recording))
                .setUsesChronometer(true).setWhen(System.currentTimeMillis() - elapsedMs)
                .addAction(action(R.string.pause, RecorderControl.ACTION_PAUSE, 1))
                .addAction(action(R.string.stop_recording, RecorderControl.ACTION_STOP, 2))
            Phase.PAUSED -> b.setContentTitle(getString(R.string.paused))
                .setContentText(app.recorder.domain.Formatters.duration(elapsedMs))
                .addAction(action(R.string.resume, RecorderControl.ACTION_RESUME, 3))
                .addAction(action(R.string.stop_recording, RecorderControl.ACTION_STOP, 2))
            else -> b.setContentTitle(getString(R.string.saving))
        }
        return b.build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.recording), NotificationManager.IMPORTANCE_LOW))
        }
    }

    override fun onDestroy() {
        // If the system destroys us mid-recording the PCM on disk is recovered next launch.
        engine?.stop(); engine = null
        abandonFocus()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "recording"
        const val NOTIF_ID = 1001
    }
}
