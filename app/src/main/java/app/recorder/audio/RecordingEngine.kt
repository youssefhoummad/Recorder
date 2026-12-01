package app.recorder.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

data class RecConfig(
    val sampleRate: Int,
    val channels: Int,
    val noiseSuppression: Boolean,
    val autoGain: Boolean,
)

/**
 * Captures raw PCM from the microphone and appends it to [pcmFile] about once a second.
 * Writing PCM first means a crash or process death never loses more than ~1 second of audio;
 * the file is encoded to M4A/WAV when recording stops (or on next launch, see RecordingFinalizer).
 */
class RecordingEngine(
    private val cfg: RecConfig,
    private val pcmFile: File,
    private val onTick: (elapsedMs: Long, level: Float) -> Unit,
    private val onStorageLow: () -> Unit,
    private val onFatal: (Throwable) -> Unit,
) {
    @Volatile private var running = false
    @Volatile private var paused = false
    private var thread: Thread? = null

    /** Whether a platform noise suppressor is really attached (set after start). */
    @Volatile var noiseSuppressorAttached = false
        private set

    @SuppressLint("MissingPermission")
    fun start() {
        val channelMask = if (cfg.channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val min = AudioRecord.getMinBufferSize(cfg.sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        require(min > 0) { "Unsupported audio configuration" }
        val bufBytes = maxOf(min * 2, cfg.sampleRate * cfg.channels * 2 / 4)
        // VOICE_RECOGNITION gives a cleaner, effect-friendly path; plain MIC otherwise.
        val source = if (cfg.noiseSuppression) MediaRecorder.AudioSource.VOICE_RECOGNITION else MediaRecorder.AudioSource.MIC
        val rec = AudioRecord(
            source, cfg.sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT, bufBytes,
        )
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "Microphone could not be opened" }

        val effects = mutableListOf<android.media.audiofx.AudioEffect>()
        if (cfg.noiseSuppression) {
            if (NoiseSuppressor.isAvailable()) {
                runCatching { NoiseSuppressor.create(rec.audioSessionId) }.getOrNull()?.let {
                    it.enabled = true; effects += it; noiseSuppressorAttached = true
                }
            }
            if (AcousticEchoCanceler.isAvailable()) {
                runCatching { AcousticEchoCanceler.create(rec.audioSessionId) }.getOrNull()?.let { it.enabled = true; effects += it }
            }
        }
        if (cfg.autoGain && AutomaticGainControl.isAvailable()) {
            runCatching { AutomaticGainControl.create(rec.audioSessionId) }.getOrNull()?.let { it.enabled = true; effects += it }
        }

        running = true
        thread = Thread({ loop(rec, effects) }, "recorder-capture").also {
            it.priority = Thread.MAX_PRIORITY
            it.start()
        }
    }

    fun pause() { paused = true }
    fun resume() { paused = false }

    /** Stops capture and waits until the PCM file is flushed and closed. */
    fun stop() {
        running = false
        // A fatal error is reported from the capture thread itself; joining
        // our own thread would stall it for the whole timeout.
        if (thread != null && thread != Thread.currentThread()) thread?.join(3000)
        thread = null
    }

    private fun loop(rec: AudioRecord, effects: List<android.media.audiofx.AudioEffect>) {
        val chunk = ShortArray(cfg.sampleRate * cfg.channels / 25) // ~40 ms
        val bytes = ByteBuffer.allocate(chunk.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        var capturing = false
        var samples = 0L
        var lastFlush = System.nanoTime()
        var lastSpaceCheck = lastFlush
        try {
            BufferedOutputStream(FileOutputStream(pcmFile, true), 1 shl 16).use { out ->
                while (running) {
                    if (paused) {
                        if (capturing) { rec.stop(); capturing = false; onTick(samples * 1000 / (cfg.sampleRate * cfg.channels), 0f) }
                        Thread.sleep(40)
                        continue
                    }
                    if (!capturing) { rec.startRecording(); capturing = true }
                    val n = rec.read(chunk, 0, chunk.size)
                    if (n < 0) throw IllegalStateException("Microphone read error $n")
                    if (n == 0) continue
                    var peak = 0
                    bytes.clear()
                    for (i in 0 until n) {
                        val v = chunk[i].toInt()
                        val a = abs(v)
                        if (a > peak) peak = a
                        bytes.putShort(v.toShort())
                    }
                    out.write(bytes.array(), 0, n * 2)
                    samples += n
                    val now = System.nanoTime()
                    if (now - lastFlush > 1_000_000_000L) { out.flush(); lastFlush = now }
                    if (now - lastSpaceCheck > 3_000_000_000L) {
                        lastSpaceCheck = now
                        if (pcmFile.parentFile?.usableSpace ?: Long.MAX_VALUE < MIN_FREE_BYTES) {
                            onStorageLow(); running = false
                        }
                    }
                    // sqrt curve so quiet speech still moves the meter
                    val level = Math.sqrt((peak / 32768.0)).toFloat().coerceIn(0f, 1f)
                    onTick(samples * 1000 / (cfg.sampleRate * cfg.channels), level)
                }
                out.flush()
            }
        } catch (t: Throwable) {
            if (running) onFatal(t)
            running = false
        } finally {
            runCatching { if (capturing) rec.stop() }
            effects.forEach { runCatching { it.release() } }
            rec.release()
        }
    }

    companion object { const val MIN_FREE_BYTES = 30L * 1024 * 1024 }
}
