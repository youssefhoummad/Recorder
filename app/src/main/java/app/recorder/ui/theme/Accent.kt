package app.recorder.ui.theme

/** The app-wide accent: red (default), navy or black, chosen in settings.
 *  Applied to the main button, selected chips, sliders, switches, selection
 *  highlight and dialog buttons. */
object Accent {
    const val RED = "red"
    const val NAVY = "navy"
    const val BLACK = "black"

    val ALL = listOf(RED, NAVY, BLACK)

    private val COLORS = mapOf(
        RED to 0xFFE53935.toInt(),
        NAVY to 0xFF1E3A5F.toInt(),
        BLACK to 0xFF212121.toInt())

    fun color(name: String): Int = COLORS[name] ?: COLORS.getValue(RED)

    private fun red(c: Int) = (c shr 16) and 0xFF
    private fun green(c: Int) = (c shr 8) and 0xFF
    private fun blue(c: Int) = c and 0xFF

    private fun lin(channel: Int): Double {
        val v = channel / 255.0
        return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
    }

    private fun luminance(c: Int): Double =
        0.2126 * lin(red(c)) + 0.7152 * lin(green(c)) + 0.0722 * lin(blue(c))

    /** WCAG contrast ratio between two opaque colors. */
    fun contrast(a: Int, b: Int): Double {
        val l1 = luminance(a)
        val l2 = luminance(b)
        val hi = maxOf(l1, l2)
        val lo = minOf(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    /** Blend two opaque colors; [fraction] is how much of [other] to mix in. */
    fun blend(color: Int, other: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        val r = (red(color) * (1 - f) + red(other) * f + 0.5f).toInt()
        val g = (green(color) * (1 - f) + green(other) * f + 0.5f).toInt()
        val b = (blue(color) * (1 - f) + blue(other) * f + 0.5f).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Readable text/icon color drawn ON the accent: white on all three of
     *  these accents (kept for future light accents). */
    fun on(color: Int): Int =
        if (luminance(color) < 0.30) 0xFFFFFFFF.toInt() else 0xFF1A1A1A.toInt()

    /** Accent lifted toward white until it reads on the given background:
     *  black (and to a lesser degree red) would be murky on the dark paper
     *  background, so they lift until contrast clears 3:1. */
    fun forBackground(accent: Int, bg: Int): Int {
        var c = accent
        var guard = 0
        while (contrast(c, bg) < 3.0 && guard < 12) {
            c = blend(c, 0xFFFFFFFF.toInt(), 0.25f)
            guard++
        }
        return c
    }

    /** Translucent accent for the text-selection highlight. */
    fun highlight(color: Int): Int =
        (90 shl 24) or (color and 0x00FFFFFF)
}
