package app.recorder.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/** Decodes a recording off the main thread into [BARS] peak values (0..1), cached on disk. */
@Singleton
class WaveformExtractor @Inject constructor(@ApplicationContext private val context: Context) {

    suspend fun peaks(id: Long, file: File, durationMs: Long, bars: Int = BARS): FloatArray = withContext(Dispatchers.IO) {
        val cache = File(context.cacheDir, "wf_${id}_${file.length()}_${file.lastModified()}_$bars.bin")
        if (cache.exists() && cache.length() == bars * 4L) {
            val bb = ByteBuffer.wrap(cache.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            return@withContext FloatArray(bars) { bb.getFloat() }
        }
        val result = runCatching { decode(file, durationMs, bars) }.getOrElse { FloatArray(bars) }
        runCatching {
            val bb = ByteBuffer.allocate(bars * 4).order(ByteOrder.LITTLE_ENDIAN)
            result.forEach { bb.putFloat(it) }
            cache.writeBytes(bb.array())
        }
        result
    }

    private fun decode(file: File, durationMs: Long, bars: Int): FloatArray {
        val peaks = FloatArray(bars)
        val ex = MediaExtractor()
        ex.setDataSource(file.path)
        val trackIdx = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        ex.selectTrack(trackIdx)
        val fmt = ex.getTrackFormat(trackIdx)
        val durUs = (if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else durationMs * 1000).coerceAtLeast(1)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var inDone = false
        var outDone = false
        // Same guard as the editor's decoder: never spin forever on a file the
        // platform decoder refuses to produce audio for.
        var idle = 0
        try {
            while (!outDone) {
                var progressed = false
                if (!inDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        progressed = true
                        val buf = codec.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    progressed = true
                } else if (o >= 0) {
                    progressed = true
                    val out = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                    val bar = ((info.presentationTimeUs.toDouble() / durUs) * bars).toInt().coerceIn(0, bars - 1)
                    var p = 0
                    out.position(info.offset); out.limit(info.offset + info.size)
                    val sb = out.asShortBuffer()
                    val cnt = info.size / 2
                    val step = maxOf(1, cnt / 256)
                    var k = 0
                    while (k < cnt) { val v = abs(sb.get(k).toInt()); if (v > p) p = v; k += step }
                    val f = p / 32768f
                    if (f > peaks[bar]) peaks[bar] = f
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                }
                if (progressed) idle = 0 else if (++idle >= 300) break
            }
        } finally {
            runCatching { codec.stop() }; codec.release(); ex.release()
        }
        val max = peaks.max().coerceAtLeast(0.05f)
        return FloatArray(bars) { (peaks[it] / max).coerceIn(0f, 1f) }
    }

    companion object { const val BARS = 160 }
}
