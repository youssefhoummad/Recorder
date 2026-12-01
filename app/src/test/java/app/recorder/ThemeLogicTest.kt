package app.recorder

import app.recorder.ui.theme.Accent
import app.recorder.ui.theme.Paper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeLogicTest {

    @Test
    fun `three accents, red default fallback`() {
        assertEquals(listOf("red", "navy", "black"), Accent.ALL)
        assertEquals(0xFFE53935.toInt(), Accent.color("red"))
        assertEquals(0xFF1E3A5F.toInt(), Accent.color("navy"))
        assertEquals(0xFF212121.toInt(), Accent.color("black"))
        assertEquals(Accent.color("red"), Accent.color("orange")) // removed v3 accent
        assertEquals(Accent.color("red"), Accent.color("nonsense"))
    }

    @Test
    fun `all three accents take white text`() {
        for (name in Accent.ALL) {
            assertEquals(0xFFFFFFFF.toInt(), Accent.on(Accent.color(name)))
        }
    }

    @Test
    fun `black lifts until readable on the dark paper`() {
        val black = Accent.color("black")
        val lifted = Accent.forBackground(black, Paper.BG_DARK)
        assertTrue(lifted != black)
        assertTrue(Accent.contrast(lifted, Paper.BG_DARK) >= 3.0)
    }

    @Test
    fun `every accent reads on the dark paper background`() {
        for (name in Accent.ALL) {
            val a = Accent.color(name)
            assertTrue("$name on dark bg", Accent.contrast(Accent.forBackground(a, Paper.BG_DARK), Paper.BG_DARK) >= 3.0)
        }
    }

    @Test
    fun `neutral gray pair`() {
        assertEquals(0xFFF6F6F4.toInt(), Paper.BG_LIGHT)
        assertEquals(0xFF121212.toInt(), Paper.BG_DARK)
        assertTrue(Accent.contrast(Paper.BG_LIGHT, Paper.BG_DARK) > 3.0)
        // his neutral text colors read on their background
        assertTrue(Accent.contrast(Paper.textPrimary(false), Paper.BG_LIGHT) >= 4.5)
        assertTrue(Accent.contrast(Paper.textPrimary(true), Paper.BG_DARK) >= 4.5)
    }

    @Test
    fun `icon aliases cover the four icons`() {
        assertEquals(setOf("red", "navy", "black", "white"), IconSwitch.COMPONENTS.keys)
        assertEquals(".icon.AliasRed", IconSwitch.COMPONENTS["red"])
        assertTrue(IconSwitch.COMPONENTS.values.all { it.startsWith(".icon.Alias") })
        assertEquals(4, IconSwitch.COMPONENTS.values.toSet().size)
    }

    @Test
    fun `removed icons fall back to red`() {
        assertEquals("red", IconSwitch.valid("orange"))
        assertEquals("red", IconSwitch.valid("charcoal"))
        assertEquals("red", IconSwitch.valid(""))
        assertEquals("navy", IconSwitch.valid("navy"))
        assertEquals("white", IconSwitch.valid("white"))
    }

    @Test
    fun `blend endpoints`() {
        val a = 0xFF000000.toInt()
        val b = 0xFFFFFFFF.toInt()
        assertEquals(a, Accent.blend(a, b, 0f))
        assertEquals(b, Accent.blend(a, b, 1f))
        assertEquals(0xFF808080.toInt(), Accent.blend(a, b, 0.5f))
    }
}
