package app.recorder.ui.theme

/** The recorder's fixed neutral look: a plain very light gray in light mode,
 *  a neutral dark gray in dark mode, with his neutral text colors. */
object Paper {
    const val BG_LIGHT = 0xFFF6F6F4.toInt()
    const val BG_DARK = 0xFF121212.toInt()
    const val CARD_LIGHT = 0xFFFFFFFF.toInt()
    const val CARD_DARK = 0xFF1F1F1F.toInt()
    const val RAISED_LIGHT = 0xFFFFFFFF.toInt()
    const val RAISED_DARK = 0xFF2A2A2A.toInt()

    fun textPrimary(dark: Boolean): Int = if (dark) 0xFFEAE7E0.toInt() else 0xFF292929.toInt()
    fun textSecondary(dark: Boolean): Int = if (dark) 0xFFAAA69E.toInt() else 0xFF77736D.toInt()
    fun textFaint(dark: Boolean): Int = if (dark) 0xFF858178.toInt() else 0xFF99948B.toInt()
}
