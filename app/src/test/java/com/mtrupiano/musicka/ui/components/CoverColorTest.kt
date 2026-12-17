package com.mtrupiano.musicka.ui.components

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverColorTest {
    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val red = 0xFFCC1111.toInt()
    private val blue = 0xFF1111CC.toInt()

    @Test
    fun greyCoversHaveNoColor() {
        assertNull(CoverColor.of(intArrayOf(black, white, 0xFF808080.toInt(), 0xFF828080.toInt())))
        assertNull(CoverColor.of(intArrayOf()))
    }

    @Test
    fun mostCommonColorWinsOverBlackAndWhite() {
        val cover = CoverColor.of(IntArray(100) { if (it < 60) black else if (it < 70) white else if (it < 90) blue else red })
        assertEquals(240f, cover!!.hue, 1f)
    }

    @Test
    fun accentIsReadableForEveryHue() {
        for (base in listOf(lightColorScheme(), darkColorScheme())) for (hue in 0 until 360 step 10) for (saturation in listOf(0.1f, 0.5f, 1f)) {
            val colors = coverColors(base, CoverColor(hue.toFloat(), saturation))
            val s = colors.scheme
            assertTrue("accent on header, hue $hue", contrast(s.primary, colors.tint) >= 4.5f)
            assertTrue("text on accent, hue $hue", contrast(s.onPrimary, s.primary) >= 4.5f)
            assertTrue("accent on background, hue $hue", contrast(s.primary, s.background) >= 4.5f)
            assertTrue("muted text on header, hue $hue", contrast(s.onSurfaceVariant, colors.tint) >= 4.5f)
        }
    }
}
