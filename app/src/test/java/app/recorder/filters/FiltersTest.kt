package app.recorder.filters

import app.recorder.audio.PcmInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class FiltersTest {
    private val rate = 44100

    private fun sine(freq: Double, frames: Int, amp: Float = 0.5f) =
        FloatArray(frames) { (amp * sin(2.0 * PI * freq * it / rate)).toFloat() }

    private fun noise(frames: Int, amp: Float, seed: Int = 42): FloatArray {
        val r = Random(seed)
        return FloatArray(frames) { ((r.nextFloat() + r.nextFloat() + r.nextFloat() - 1.5f) / 1.5f) * amp }
    }

    /** Dominant frequency (Hz) of a window inside x, via the app's own FFT. */
    private fun peakFreq(x: FloatArray, from: Int): Double {
        val n = 8192
        val fft = Fft(n)
        val re = FloatArray(n)
        val im = FloatArray(n)
        for (i in 0 until n) re[i] = x[from + i] * (0.5 * (1.0 - cos(2.0 * PI * i / n))).toFloat()
        fft.transform(re, im, false)
        var best = 0; var bestMag = 0f
        for (k in 1..n / 2) {
            val m = re[k] * re[k] + im[k] * im[k]
            if (m > bestMag) { bestMag = m; best = k }
        }
        return best.toDouble() * rate / n
    }

    private fun writePcm(f: File, x: FloatArray, channels: Int = 1) {
        val bb = ByteBuffer.allocate(x.size * 2 * channels).order(ByteOrder.LITTLE_ENDIAN)
        for (v in x) repeat(channels) { bb.putShort((v * 32767f).toInt().coerceIn(-32768, 32767).toShort()) }
        f.writeBytes(bb.array())
    }

    private fun readPcm(f: File): FloatArray {
        val b = f.readBytes()
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.size / 2) { bb.getShort() / 32768f }
    }

    private fun tmp(prefix: String): File {
        val f = File.createTempFile(prefix, ".pcm")
        f.deleteOnExit()
        return f
    }

    @Test fun fftRoundTrip() {
        val n = 1024
        val fft = Fft(n)
        val src = noise(n, 0.8f)
        val re = src.copyOf(); val im = FloatArray(n)
        fft.transform(re, im, false)
        fft.transform(re, im, true)
        var err = 0f
        for (i in 0 until n) err = maxOf(err, abs(re[i] - src[i]))
        assertTrue("round trip error $err", err < 1e-3f)
    }

    @Test fun pitchUpOctaveDoublesFrequency() {
        val frames = BLOCK * 344
        val x = sine(440.0, frames)
        val ps = PitchShifter(12, rate)
        var p = 0
        while (p < frames) { val buf = x.copyOfRange(p, p + BLOCK); ps.process(buf, BLOCK); buf.copyInto(x, p); p += BLOCK }
        val f = peakFreq(x, frames / 2)
        assertTrue("expected ~880 Hz, got $f", abs(f - 880.0) < 880.0 * 0.05)
        assertTrue("not silent", rms(x, frames / 2, frames) > 0.1)
    }

    @Test fun pitchDownOctaveHalvesFrequency() {
        val frames = BLOCK * 344
        val x = sine(440.0, frames)
        val ps = PitchShifter(-12, rate)
        var p = 0
        while (p < frames) { val buf = x.copyOfRange(p, p + BLOCK); ps.process(buf, BLOCK); buf.copyInto(x, p); p += BLOCK }
        val f = peakFreq(x, frames / 2)
        assertTrue("expected ~220 Hz, got $f", abs(f - 220.0) < 220.0 * 0.05)
    }

    @Test fun pitchZeroLeavesSignalAlone() {
        val frames = BLOCK * 100
        val x = sine(440.0, frames)
        val before = x.copyOf()
        ChannelChain(rate, FilterSettings(semitones = 0, echo = 0f, noise = 0f), null).process(x, frames)
        assertTrue(x.contentEquals(before))
    }

    @Test fun echoRepeatsAfter320ms() {
        val frames = BLOCK * 200
        val x = FloatArray(frames)
        x[0] = 1f
        val e = Echo(rate, 1f)
        var p = 0
        while (p < frames) { val buf = x.copyOfRange(p, p + BLOCK); e.process(buf, BLOCK); buf.copyInto(x, p); p += BLOCK }
        val tapAt = (rate * 0.32).toInt()
        var peak = 0f
        for (i in tapAt - 8..tapAt + 8) peak = maxOf(peak, abs(x[i]))
        assertTrue("echo tap at 320 ms too quiet: $peak", peak > 0.5f)
        var pre = 0f
        for (i in 100 until tapAt - 100) pre = maxOf(pre, abs(x[i]))
        assertTrue("signal before the tap: $pre", pre < 0.01f)
    }

    @Test fun noiseReducerDropsNoiseKeepsTone() {
        val sec = rate / BLOCK * BLOCK // whole blocks per second
        val nse = noise(4 * sec, 0.05f)
        val x = FloatArray(4 * sec) { nse[it] }
        // tone bursts in seconds 2 and 4, pauses (noise only) in 1 and 3
        for (i in sec until 2 * sec) x[i] += (0.3f * sin(2.0 * PI * 440 * i / rate)).toFloat()
        for (i in 3 * sec until 4 * sec) x[i] += (0.3f * sin(2.0 * PI * 440 * i / rate)).toFloat()
        val profile = NoiseProfile.fromSamples(x)
        val out = x.copyOf()
        val nr = NoiseReducer(profile.mag, 1f)
        var p = 0
        while (p < out.size) { val buf = out.copyOfRange(p, p + BLOCK); nr.process(buf, BLOCK); buf.copyInto(out, p); p += BLOCK }
        val margin = 2048
        val noiseIn = rms(x, margin, sec - margin)
        val noiseOut = rms(out, margin, sec - margin)
        val toneIn = rms(x, sec + margin, 2 * sec - margin)
        val toneOut = rms(out, sec + margin, 2 * sec - margin)
        assertTrue("noise floor: in=$noiseIn out=$noiseOut", noiseOut < noiseIn * 0.5)
        assertTrue("tone: in=$toneIn out=$toneOut", toneOut > toneIn * 0.5)
    }

    @Test fun pipelineIdentityCopiesInput() {
        val frames = BLOCK * 120
        val x = sine(330.0, frames, 0.4f)
        val src = tmp("fx_src"); val dst = tmp("fx_dst")
        writePcm(src, x)
        val written = FilterPipeline.render(src, dst, PcmInfo(rate, 1, frames.toLong()), FilterSettings())
        assertEquals(frames.toLong(), written)
        val y = readPcm(dst)
        assertEquals(frames, y.size)
        var err = 0f
        for (i in 0 until frames) err = maxOf(err, abs(y[i] - x[i]))
        assertTrue("identity error $err", err < 0.001f)
        src.delete(); dst.delete()
    }

    @Test fun pipelineEchoAddsTail() {
        val frames = BLOCK * 120
        val x = sine(330.0, frames, 0.4f)
        val src = tmp("fx_src"); val dst = tmp("fx_dst")
        writePcm(src, x)
        val s = FilterSettings(echo = 0.8f)
        val written = FilterPipeline.render(src, dst, PcmInfo(rate, 1, frames.toLong()), s)
        assertEquals(frames + 3 * rate, written.toInt())
        assertEquals((frames + 3 * rate) * 2L, dst.length())
        src.delete(); dst.delete()
    }

    @Test fun pipelineNoiseLatencyTrimmed() {
        val frames = BLOCK * 400
        val x = sine(440.0, frames, 0.4f)
        val nse = noise(frames, 0.02f)
        for (i in x.indices) x[i] += nse[i]
        val src = tmp("fx_src"); val dst = tmp("fx_dst")
        writePcm(src, x)
        val s = FilterSettings(noise = 0.7f)
        val written = FilterPipeline.render(src, dst, PcmInfo(rate, 1, frames.toLong()), s)
        assertEquals(frames.toLong(), written)
        val y = readPcm(dst)
        // Latency is trimmed, so the tone still starts at the same place.
        val f = peakFreq(y, frames / 2)
        assertTrue("tone moved or lost: $f", abs(f - 440.0) < 40.0)
        src.delete(); dst.delete()
    }

    @Test fun pipelineNeverClipsHard() {
        val frames = BLOCK * 120
        val x = sine(330.0, frames, 0.9f)
        val src = tmp("fx_src"); val dst = tmp("fx_dst")
        writePcm(src, x)
        FilterPipeline.render(src, dst, PcmInfo(rate, 1, frames.toLong()), FilterSettings(echo = 1f))
        val y = readPcm(dst)
        val peak = peakAbs(y)
        // Soft clipping keeps every sample strictly below full scale (a hard clip would rail at 32767/32768).
        assertTrue("peak $peak", peak < 0.9999f)
        src.delete(); dst.delete()
    }

    @Test fun estimatorFindsQuietFrames() {
        val sec = rate / BLOCK * BLOCK
        val x = FloatArray(4 * sec)
        val nse = noise(4 * sec, 0.04f)
        for (i in x.indices) x[i] = nse[i]
        for (i in sec until 2 * sec) x[i] += (0.4f * sin(2.0 * PI * 300 * i / rate)).toFloat()
        val p = NoiseProfile.fromSamples(x)
        // 300 Hz bin region should carry much less estimated noise than a loud tone frame would.
        assertTrue(p.mag.size == NR_N / 2 + 1)
        assertTrue("profile should be non-zero for real noise", p.mag.slice(10 until 100).max() > 0f)
    }
}
