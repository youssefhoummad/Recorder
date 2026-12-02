package app.recorder.filters

import app.recorder.audio.PcmInfo
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.tanh

/**
 * Streams a decoded PCM cache file (16-bit interleaved little-endian, see PcmDecoder) through
 * the effect chain and writes a new PCM file. Pure JVM so the unit tests run it directly.
 */
object FilterPipeline {

    private const val CHUNK = 4096 // frames per block, a multiple of BLOCK

    /**
     * Renders at most [maxFrames] input frames of [input] into [output] and returns the number
     * of output frames written (input frames plus the echo tail). The chain's latency is
     * trimmed from the start so the result stays in sync with the original.
     */
    fun render(
        input: File,
        output: File,
        info: PcmInfo,
        settings: FilterSettings,
        maxFrames: Long = Long.MAX_VALUE,
        onProgress: (Float) -> Unit = {},
    ): Long {
        val ch = info.channels
        val bpf = 2 * ch
        val totalIn = min(info.frames, maxFrames)
        require(totalIn > 0) { "empty input" }

        // Passes 1-2 (noise reduction only): learn the room/mic noise from the quiet parts.
        var noise: FloatArray? = null
        if (settings.noise > 0.001f) {
            val est = NoiseEstimator()
            feedEstimator(input, ch, bpf, totalIn) { x, n -> est.passA(x, n) }
            est.endA()
            feedEstimator(input, ch, bpf, totalIn) { x, n -> est.passB(x, n) }
            noise = est.profile().mag
        }

        val chains = Array(ch) { ChannelChain(info.sampleRate, settings, noise) }
        val latency = chains[0].latency
        val tail = chains[0].tailFrames
        val outFrames = totalIn + tail
        val feedFrames = (totalIn + latency + tail + BLOCK - 1) / BLOCK * BLOCK

        val bytes = ByteArray(CHUNK * bpf)
        val planes = Array(ch) { FloatArray(CHUNK) }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var writtenTotal = 0L

        BufferedInputStream(FileInputStream(input), 1 shl 16).use { inp ->
            BufferedOutputStream(FileOutputStream(output), 1 shl 16).use { out ->
                var fed = 0L
                var emitted = 0L
                var written = 0L
                while (fed < feedFrames) {
                    val realAvail = totalIn - fed
                    val wantReal = if (realAvail <= 0) 0 else min(CHUNK.toLong(), realAvail).toInt()
                    var got = 0
                    if (wantReal > 0) {
                        var need = wantReal * bpf
                        var off = 0
                        while (need > 0) {
                            val n = inp.read(bytes, off, need)
                            if (n <= 0) break
                            off += n; need -= n
                        }
                        got = off / bpf
                    }
                    for (c in 0 until ch) java.util.Arrays.fill(planes[c], 0f)
                    bb.clear()
                    bb.limit(got * bpf)
                    var f = 0
                    while (bb.remaining() >= bpf) {
                        for (c in 0 until ch) planes[c][f] = bb.getShort() / 32768f
                        f++
                    }
                    // Whole blocks keep the noise reducer's hop arithmetic valid.
                    for (c in 0 until ch) chains[c].process(planes[c], CHUNK)
                    fed += CHUNK
                    var start = 0
                    if (emitted < latency) start = min(CHUNK.toLong(), latency - emitted).toInt()
                    emitted += CHUNK
                    bb.clear()
                    for (i in start until CHUNK) {
                        if (written >= outFrames) break
                        for (c in 0 until ch) bb.putShort((softClip(planes[c][i]) * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                        written++
                    }
                    out.write(bytes, 0, bb.position())
                    writtenTotal = written
                    onProgress((written.toFloat() / outFrames).coerceIn(0f, 1f))
                }
            }
        }
        return writtenTotal
    }

    /** Mixes the input down to mono and hands it to [sink] in CHUNK-sized blocks. */
    private fun feedEstimator(input: File, ch: Int, bpf: Int, totalIn: Long, sink: (FloatArray, Int) -> Unit) {
        val bytes = ByteArray(CHUNK * bpf)
        val mono = FloatArray(CHUNK)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        BufferedInputStream(FileInputStream(input), 1 shl 16).use { inp ->
            var done = 0L
            while (done < totalIn) {
                val want = min(CHUNK.toLong(), totalIn - done).toInt()
                var need = want * bpf
                var off = 0
                while (need > 0) {
                    val n = inp.read(bytes, off, need)
                    if (n <= 0) break
                    off += n; need -= n
                }
                val frames = off / bpf
                if (frames <= 0) break
                bb.clear()
                bb.limit(off)
                var f = 0
                while (bb.remaining() >= bpf) {
                    var s = 0f
                    for (c in 0 until ch) s += bb.getShort() / 32768f
                    mono[f++] = s / ch
                }
                sink(mono, frames)
                done += frames
            }
        }
    }

    /** Transparent below the knee, capped a hair under full scale above it. */
    private const val KNEE = 0.95f
    private const val CEILING = 0.9999f

    private fun softClip(x: Float): Float {
        val a = abs(x)
        if (a <= KNEE) return x
        val over = (a - KNEE) / (1f - KNEE)
        return Math.signum(x) * (KNEE + (1f - KNEE) * tanh(over)).coerceAtMost(CEILING)
    }
}
