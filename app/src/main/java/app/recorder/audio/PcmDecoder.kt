package app.recorder.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder
import kotlin.math.abs

data class PcmInfo(val sampleRate: Int, val channels: Int, val frames: Long)

/** Decodes any supported recording into a raw 16-bit PCM file, so edits work on disk, not in memory. */
object PcmDecoder {
    fun decode(src: File, outPcm: File, onProgress: (Float) -> Unit = {}): PcmInfo {
        val ex = MediaExtractor()
        ex.setDataSource(src.path)
        val idx = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        ex.selectTrack(idx)
        val fmt = ex.getTrackFormat(idx)
        val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1) else 1L
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0); codec.start()
        val info = MediaCodec.BufferInfo()
        var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var bytes = 0L
        var inDone = false; var outDone = false
        // A decoder that never emits (damaged file, unsupported profile) used to spin
        // here forever; the editor and filters screens then hung with no way out.
        var idle = 0
        try {
            BufferedOutputStream(FileOutputStream(outPcm), 1 shl 16).use { out ->
                val tmp = ByteArray(1 shl 16)
                while (!outDone) {
                    var progressed = false
                    if (!inDone) {
                        val i = codec.dequeueInputBuffer(2_000)
                        if (i >= 0) {
                            progressed = true
                            val buf = codec.getInputBuffer(i)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                            else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 2_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        progressed = true
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    } else if (o >= 0) {
                        progressed = true
                        val b = codec.getOutputBuffer(o)!!
                        b.position(info.offset); b.limit(info.offset + info.size)
                        while (b.hasRemaining()) {
                            val n = minOf(tmp.size, b.remaining()); b.get(tmp, 0, n); out.write(tmp, 0, n); bytes += n
                        }
                        onProgress((info.presentationTimeUs.toFloat() / durUs).coerceIn(0f, 1f))
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    }
                    if (progressed) idle = 0 else if (++idle >= 1500) throw IllegalStateException("decoder stalled")
                }
            }
        } finally { runCatching { codec.stop() }; codec.release(); ex.release() }
        return PcmInfo(rate, ch, bytes / (2L * ch))
    }

    /** [bars] peak values 0..1 across the whole file. */
    fun peaks(pcm: File, info: PcmInfo, bars: Int): FloatArray {
        val out = FloatArray(bars)
        val bytesPerFrame = 2 * info.channels
        val framesPerBar = (info.frames / bars).coerceAtLeast(1)
        java.io.RandomAccessFile(pcm, "r").use { raf ->
            val buf = ByteArray(1 shl 16)
            var frame = 0L
            while (true) {
                val n = raf.read(buf); if (n <= 0) break
                val bb = java.nio.ByteBuffer.wrap(buf, 0, n).order(ByteOrder.LITTLE_ENDIAN)
                while (bb.remaining() >= bytesPerFrame) {
                    var p = 0
                    for (c in 0 until info.channels) p = maxOf(p, abs(bb.getShort().toInt()))
                    val bar = (frame / framesPerBar).toInt().coerceAtMost(bars - 1)
                    val v = p / 32768f
                    if (v > out[bar]) out[bar] = v
                    frame++
                }
            }
        }
        val max = out.max().coerceAtLeast(0.05f)
        return FloatArray(bars) { out[it] / max }
    }

    /** Copies the kept ranges (frames) into a new PCM file. */
    fun concat(src: File, dst: File, info: PcmInfo, ranges: List<LongRange>) {
        val bpf = 2L * info.channels
        java.io.RandomAccessFile(src, "r").use { raf ->
            BufferedOutputStream(FileOutputStream(dst), 1 shl 16).use { out ->
                val buf = ByteArray(1 shl 16)
                for (r in ranges) {
                    raf.seek(r.first * bpf)
                    var left = (r.last - r.first + 1) * bpf
                    while (left > 0) {
                        val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n <= 0) break
                        out.write(buf, 0, n); left -= n
                    }
                }
            }
        }
    }
}
