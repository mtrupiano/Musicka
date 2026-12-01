package com.mtrupiano.musicka.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LibraryFilterTest {
    private data class Song(val title: String, val artist: String, val album: String)

    private val songs = listOf(
        Song("Devils Haircut", "Beck", "Odelay"),
        Song("Loser", "Beck", "Mellow Gold"),
        Song("Hymne à l'amour", "Édith Piaf", "Best Of"),
        Song("Odelay Interlude", "Someone Else", "Other"),
    )
    private val index = LibraryFilter.index(songs) { listOf(it.title, it.artist, it.album) }

    @Test
    fun blankQueryReturnsEverythingInOrder() {
        assertSame(songs, index.filter(""))
        assertSame(songs, index.filter("   "))
    }

    @Test
    fun matchesAnyFieldIgnoringCaseAndAccents() {
        assertEquals(listOf(songs[0], songs[1]), index.filter("BECK"))
        assertEquals(listOf(songs[2]), index.filter("edith"))
        assertEquals(listOf(songs[2]), index.filter("hymne a"))
    }

    @Test
    fun everyWordMustMatchButAcrossFields() {
        assertEquals(listOf(songs[0]), index.filter("beck odelay"))
        assertEquals(listOf(songs[0], songs[3]), index.filter("odelay"))
        assertEquals(emptyList<Song>(), index.filter("beck piaf"))
    }

    @Test
    fun wordsDontMatchAcrossFieldBoundaries() {
        // "Haircut" + "Beck" joined must not let "cutbeck" match.
        assertEquals(emptyList<Song>(), index.filter("cutbeck"))
    }
}
