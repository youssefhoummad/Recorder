package app.recorder.filters

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Voice filters: pure Kotlin DSP, no Android classes, so it is unit tested on the JVM.
 * Everything is streaming: stages take a block, change it in place, and never need the
 * whole recording in memory. Blocks fed to a chain must be a multiple of [BLOCK] frames.
 */
const val BLOCK = 256

data class FilterSettings(
    /** Pitch change in semitones, -6..+6 (0 = off). */
    val semitones: Int = 0,
    /** Echo amount 0..1 (0 = off). */
    val echo: Float = 0f,
    /** Noise reduction strength 0..1 (0 = off). */
    val noise: Float = 0f,
) {
    val isIdentity: Boolean get() = semitones == 0 && echo <= 0.001f && noise <= 0.001f
}

internal class Fft(val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2.0 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2.0 * PI * it / n).toFloat() }
    private val rev = IntArray(n)

    init {
        var bits = 0
        while ((1 shl bits) < n) bits++
        for (i in 0 until n) {
            var r = 0
            for (b in 0 until bits) if (i and (1 shl b) != 0) r = r or (1 shl (bits - 1 - b))
            rev[i] = r
        }
    }

    fun transform(re: FloatArray, im: FloatArray, inverse: Boolean) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var start = 0
            while (start < n) {
                for (k in 0 until half) {
                    val wr = cosT[k * step]
                    val wi = if (inverse) sinT[k * step] else -sinT[k * step]
                    val a = start + k
                    val b = a + half
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
                start += size
            }
            size *= 2
        }
        if (inverse) {
            val s = 1f / n
            for (i in 0 until n) { re[i] *= s; im[i] *= s }
        }
    }
}

internal const val NR_N = 1024
internal const val NR_HOP = 256

internal fun sqrtHann(n: Int) = FloatArray(n) { sqrt(0.5 * (1.0 - cos(2.0 * PI * it / n))).toFloat() }

/** Average background-noise magnitude spectrum (NR_N/2+1 bins). */
class NoiseProfile(val mag: FloatArray) {
    companion object {
        /** Convenience for tests and short clips: estimate from one in-memory signal. */
        fun fromSamples(x: FloatArray): NoiseProfile {
            val e = NoiseEstimator()
            var i = 0
            while (i < x.size) { val n = min(4096, x.size - i); e.passA(x.copyOfRange(i, i + n), n); i += n }
            e.endA()
            i = 0
            while (i < x.size) { val n = min(4096, x.size - i); e.passB(x.copyOfRange(i, i + n), n); i += n }
            return e.profile()
        }
    }
}

/**
 * Two-pass noise estimate. Pass A measures frame loudness; pass B averages the spectrum of the
 * quietest 15 percent of frames (the pauses between words), which is the room/mic noise.
 */
class NoiseEstimator {
    private val frame = NR_N
    private val hop = 512
    private val fft = Fft(frame)
    private val win = sqrtHann(frame)
    private val energies = ArrayList<Float>()
    private var threshold = 0f
    private val acc = DoubleArray(frame / 2 + 1)
    private var count = 0
    private val re = FloatArray(frame)
    private val im = FloatArray(frame)
    private var buf = FloatArray(frame)
    private var fill = 0
    private var onFrame: (FloatArray) -> Unit = {}

    private fun feed(x: FloatArray, n: Int) {
        for (i in 0 until n) {
            buf[fill++] = x[i]
            if (fill == frame) {
                onFrame(buf)
                System.arraycopy(buf, hop, buf, 0, frame - hop)
                fill = frame - hop
            }
        }
    }

    fun passA(x: FloatArray, n: Int) {
        onFrame = { f ->
            var s = 0.0
            for (v in f) s += v * v
            energies.add((s / frame).toFloat())
        }
        feed(x, n)
    }

    fun endA() {
        fill = 0
        if (energies.size >= 4) {
            val sorted = energies.toFloatArray().also { it.sort() }
            threshold = sorted[(sorted.size * 0.15).toInt().coerceAtMost(sorted.size - 1)]
        } else threshold = -1f
    }

    fun passB(x: FloatArray, n: Int) {
        onFrame = { f ->
            var s = 0.0
            for (v in f) s += v * v
            if (threshold >= 0f && (s / frame).toFloat() <= threshold) {
                for (i in 0 until frame) { re[i] = f[i] * win[i]; im[i] = 0f }
                fft.transform(re, im, false)
                for (k in 0..frame / 2) acc[k] += sqrt((re[k] * re[k] + im[k] * im[k]).toDouble())
                count++
            }
        }
        feed(x, n)
    }

    fun profile(): NoiseProfile =
        NoiseProfile(FloatArray(frame / 2 + 1) { if (count > 0) (acc[it] / count).toFloat() else 0f })
}

/** Spectral-subtraction noise reducer (50 ms-ish frames, 75% overlap). Latency = NR_N - NR_HOP frames. */
class NoiseReducer(private val noise: FloatArray, strength: Float) {
    private val n = NR_N
    private val hop = NR_HOP
    private val fft = Fft(n)
    private val win = sqrtHann(n)
    private val hist = FloatArray(n)
    private val outAcc = FloatArray(n)
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    private val g = FloatArray(n / 2 + 1)
    private val prev = FloatArray(n / 2 + 1) { 1f }
    private val alpha = 1f + 2.5f * strength.coerceIn(0f, 1f)
    private val beta = 0.5f - 0.42f * strength.coerceIn(0f, 1f)
    val latency: Int get() = n - hop

    /** In place. [len] must be a multiple of BLOCK. */
    fun process(x: FloatArray, len: Int) {
        var p = 0
        while (p + hop <= len) {
            System.arraycopy(hist, hop, hist, 0, n - hop)
            System.arraycopy(x, p, hist, n - hop, hop)
            frame()
            System.arraycopy(outAcc, 0, x, p, hop)
            System.arraycopy(outAcc, hop, outAcc, 0, n - hop)
            java.util.Arrays.fill(outAcc, n - hop, n, 0f)
            p += hop
        }
    }

    private fun frame() {
        for (i in 0 until n) { re[i] = hist[i] * win[i]; im[i] = 0f }
        fft.transform(re, im, false)
        val half = n / 2
        for (k in 0..half) {
            val mag = sqrt(re[k] * re[k] + im[k] * im[k]) + 1e-9f
            g[k] = max(beta, min(1f, 1f - alpha * noise[k] / mag))
        }
        for (k in 0..half) {
            val a = if (k > 0) g[k - 1] else g[k]
            val b = if (k < half) g[k + 1] else g[k]
            val sm = (a + 2f * g[k] + b) / 4f
            val t = if (sm >= prev[k]) sm else 0.5f * prev[k] + 0.5f * sm
            prev[k] = t
            re[k] *= t; im[k] *= t
            if (k in 1 until half) { re[n - k] *= t; im[n - k] *= t }
        }
        fft.transform(re, im, true)
        for (i in 0 until n) outAcc[i] += re[i] * win[i] * 0.5f
    }
}

/** Pitch shift without changing duration: two crossfading read heads on a delay line. */
class PitchShifter(semitones: Int, rate: Int) {
    private val ratio = 2.0.pow(semitones / 12.0)
    private val w = (rate * 0.045).toInt().coerceAtLeast(512).toDouble()
    private val size = (w * 2).toInt() + 8
    private val ring = FloatArray(size)
    private var pos = 0
    private var d1 = 0.0
    private var d2 = w / 2
    val latency: Int get() = (w / 2).toInt()

    private fun read(delay: Double): Float {
        var p = pos - delay
        while (p < 0) p += size
        val i0 = p.toInt()
        val f = (p - i0).toFloat()
        val a = ring[i0 % size]
        val b = ring[(i0 + 1) % size]
        return a + (b - a) * f
    }

    fun process(x: FloatArray, len: Int) {
        val step = 1.0 - ratio
        for (i in 0 until len) {
            ring[pos] = x[i]
            val g1 = (0.5 * (1.0 - cos(2.0 * PI * d1 / w))).toFloat()
            val g2 = (0.5 * (1.0 - cos(2.0 * PI * d2 / w))).toFloat()
            x[i] = g1 * read(d1) + g2 * read(d2)
            pos = (pos + 1) % size
            d1 += step; d2 += step
            if (d1 >= w) d1 -= w else if (d1 < 0) d1 += w
            if (d2 >= w) d2 -= w else if (d2 < 0) d2 += w
        }
    }
}

/** Feedback echo, 320 ms between repeats. */
class Echo(rate: Int, amount: Float) {
    private val a = amount.coerceIn(0f, 1f)
    private val len = (rate * 0.32).toInt()
    private val buf = FloatArray(len)
    private var pos = 0
    private val mix = 0.25f + 0.45f * a
    private val fb = 0.2f + 0.4f * a
    private val dry = 1f - 0.2f * a

    fun process(x: FloatArray, n: Int) {
        for (i in 0 until n) {
            val d = buf[pos]
            val s = x[i]
            buf[pos] = s + fb * d
            x[i] = dry * s + mix * d
            pos = (pos + 1) % len
        }
    }
}

/** One channel's effects in a fixed order: noise reduction, then pitch, then echo. */
class ChannelChain(rate: Int, private val s: FilterSettings, noise: FloatArray?) {
    private val nr = if (s.noise > 0.001f && noise != null) NoiseReducer(noise, s.noise) else null
    private val ps = if (s.semitones != 0) PitchShifter(s.semitones, rate) else null
    private val echo = if (s.echo > 0.001f) Echo(rate, s.echo) else null
    val latency: Int = (nr?.latency ?: 0) + (ps?.latency ?: 0)
    /** Extra frames after the input ends so the echo can ring out. */
    val tailFrames: Int = if (echo != null) (rate * 3) else 0

    fun process(x: FloatArray, n: Int) {
        nr?.process(x, n)
        ps?.process(x, n)
        echo?.process(x, n)
    }
}

internal fun rms(x: FloatArray, from: Int = 0, to: Int = x.size): Double {
    var s = 0.0
    for (i in from until to) s += x[i].toDouble() * x[i]
    return sqrt(s / max(1, to - from))
}

internal fun peakAbs(x: FloatArray): Float { var m = 0f; for (v in x) m = max(m, abs(v)); return m }
