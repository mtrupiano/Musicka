package com.mtrupiano.musicka.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class FastScrollbarTest {
    private val eps = 1e-4f

    @Test
    fun thumbSizeIsTheVisibleShareWithAMinimum() {
        assertEquals(0.1f, ThumbGeometry.of(100, 10, 0f, minHeight = 0.05f).height, eps)
        assertEquals(0.05f, ThumbGeometry.of(20_000, 10, 0f, minHeight = 0.05f).height, eps)
    }

    @Test
    fun thumbTravelsTheTrackAsTheListScrolls() {
        assertEquals(0f, ThumbGeometry.of(100, 10, 0f, 0.05f).top, eps)
        assertEquals(0.45f, ThumbGeometry.of(100, 10, 45f, 0.05f).top, eps) // halfway: (1 - 0.1) / 2
        assertEquals(0.9f, ThumbGeometry.of(100, 10, 90f, 0.05f).top, eps) // bottom of the track
        assertEquals(0.9f, ThumbGeometry.of(100, 10, 500f, 0.05f).top, eps) // clamped
    }

    @Test
    fun draggingMapsTrackPositionBackToTheList() {
        // Inverse of the thumb placement, including with the minimum thumb size on a huge list.
        for ((total, visible) in listOf(100 to 10, 20_000 to 9)) {
            val g = ThumbGeometry.of(total, visible, 0f, 0.05f)
            for (pos in listOf(0f, 1234f.coerceAtMost((total - visible).toFloat()), (total - visible).toFloat())) {
                val top = ThumbGeometry.of(total, visible, pos, 0.05f).top
                assertEquals(pos, ThumbGeometry.positionFor(top, g.height, total, visible), 0.01f)
            }
        }
        assertEquals(0f, ThumbGeometry.positionFor(0.5f, 1f, 5, 5), eps) // nothing to scroll
    }

    @Test
    fun sectionLettersIgnoreCaseAccentsAndSpaces() {
        assertEquals("A", sectionLetter("abba"))
        assertEquals("E", sectionLetter("Édith Piaf"))
        assertEquals("B", sectionLetter("  beck"))
        assertEquals("#", sectionLetter("2Pac"))
        assertEquals("#", sectionLetter("\"Black!\""))
        assertEquals("#", sectionLetter("坂本龍一"))
        assertEquals("#", sectionLetter(null))
    }
}
