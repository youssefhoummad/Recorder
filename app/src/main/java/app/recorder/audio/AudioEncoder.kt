package app.recorder.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import app.recorder.domain.AudioFormat
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Turns the raw PCM file written by the engine into a playable file. */
object AudioEncoder {

    /** Returns the format actually written (OPUS falls back to M4A until the Opus encoder lands). */
    fun encode(
        pcm: File, out: File, format: AudioFormat, sampleRate: Int, channels: Int, bitrateKbps: Int,
        onProgress: (Float) -> Unit = {},
    ): AudioFormat = when (format) {
        AudioFormat.WAV -> { writeWav(pcm, out, sampleRate, channels, onProgress); AudioFormat.WAV }
        AudioFormat.OPUS -> {
            // Opus needs Android 10+ and a supported rate; anything else quietly becomes M4A.
            val ok = android.os.Build.VERSION.SDK_INT >= 29 && sampleRate in OPUS_RATES &&
                runCatching { encodeCodec(MediaFormat.MIMETYPE_AUDIO_OPUS, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG, pcm, out, sampleRate, channels, bitrateKbps, onProgress) }.isSuccess
            if (ok) AudioFormat.OPUS else { out.delete(); encodeAac(pcm, out, sampleRate, channels, bitrateKbps, onProgress); AudioFormat.M4A }
        }
        else -> { encodeAac(pcm, out, sampleRate, channels, bitrateKbps, onProgress); AudioFormat.M4A }
    }

    val OPUS_RATES = setOf(8000, 12000, 16000, 24000, 48000)

    private fun encodeAac(pcm: File, out: File, rate: Int, ch: Int, kbps: Int, onProgress: (Float) -> Unit) =
        encodeCodec(MediaFormat.MIMETYPE_AUDIO_AAC, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4, pcm, out, rate, ch, kbps, onProgress)

    fun writeWav(pcm: File, out: File, rate: Int, ch: Int, onProgress: (Float) -> Unit) {
        val dataLen = pcm.length()
        RandomAccessFile(out, "rw").use { raf ->
            raf.setLength(0)
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()); h.putInt((36 + dataLen).toInt()); h.put("WAVE".toByteArray())
            h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(ch.toShort())
            h.putInt(rate); h.putInt(rate * ch * 2); h.putShort((ch * 2).toShort()); h.putShort(16)
            h.put("data".toByteArray()); h.putInt(dataLen.toInt())
            raf.write(h.array())
            FileInputStream(pcm).use { ins ->
                val buf = ByteArray(1 shl 16)
                var done = 0L
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    raf.write(buf, 0, n); done += n
                    onProgress(done.toFloat() / dataLen.coerceAtLeast(1))
                }
            }
        }
    }

    private fun encodeCodec(mime: String, muxFormat: Int, pcm: File, out: File, rate: Int, ch: Int, kbps: Int, onProgress: (Float) -> Unit) {
        val fmt = MediaFormat.createAudioFormat(mime, rate, ch).apply {
            if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 16)
        }
        val codec = MediaCodec.createEncoderByType(mime)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        if (out.exists()) out.delete()
        val muxer = MediaMuxer(out.path, muxFormat)
        var track = -1
        var muxerStarted = false
        val info = MediaCodec.BufferInfo()
        val total = pcm.length().coerceAtLeast(1)
        var inputDone = false
        var outputDone = false
        var readBytes = 0L
        // A codec that stops producing output (unsupported rate, dead encoder) would
        // otherwise spin here forever and leave the recording stuck on "saving".
        var idle = 0
        try {
            FileInputStream(pcm).use { ins ->
                val tmp = ByteArray(1 shl 16)
                while (!outputDone) {
                    var progressed = false
                    if (!inputDone) {
                        val idx = codec.dequeueInputBuffer(2_000)
                        if (idx >= 0) {
                            progressed = true
                            val buf = codec.getInputBuffer(idx)!!
                            buf.clear()
                            val n = ins.read(tmp, 0, minOf(tmp.size, buf.capacity()))
                            if (n <= 0) {
                                codec.queueInputBuffer(idx, 0, 0, ptsUs(readBytes, rate, ch), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                buf.put(tmp, 0, n)
                                codec.queueInputBuffer(idx, 0, n, ptsUs(readBytes, rate, ch), 0)
                                readBytes += n
                                onProgress(readBytes.toFloat() / total)
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 2_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            track = muxer.addTrack(codec.outputFormat); muxer.start(); muxerStarted = true
                            progressed = true
                        }
                        o >= 0 -> {
                            progressed = true
                            val data = codec.getOutputBuffer(o)!!
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0 && muxerStarted) {
                                data.position(info.offset); data.limit(info.offset + info.size)
                                muxer.writeSampleData(track, data, info)
                            }
                            codec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                    if (progressed) idle = 0 else if (++idle >= 1500) break
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release()
            runCatching { if (muxerStarted) muxer.stop() }; runCatching { muxer.release() }
        }
        // Never hand back a path for a file the encoder did not actually write.
        if (track < 0 || !muxerStarted) throw IllegalStateException("encoder produced no audio")
    }

    private fun ptsUs(bytes: Long, rate: Int, ch: Int) = bytes / (2L * ch) * 1_000_000L / rate
}
