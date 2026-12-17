package com.mtrupiano.musicka.data.scan

import com.mtrupiano.musicka.data.db.SourceEntity
import com.mtrupiano.musicka.data.db.SourceType
import com.mtrupiano.musicka.data.scan.BackgroundScans.Companion.STALE_AFTER_MS
import com.mtrupiano.musicka.data.scan.BackgroundScans.Companion.sharesDue
import com.mtrupiano.musicka.data.scan.LibraryScanWorker.Companion.decide
import com.mtrupiano.musicka.data.scan.LibraryScanWorker.Companion.newMusicMessage
import com.mtrupiano.musicka.data.scan.LibraryScanWorker.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundScansTest {
    private val now = 1_000_000_000L
    private fun share(lastScanAt: Long?, enabled: Boolean = true) =
        SourceEntity(type = SourceType.SMB, name = "NAS", uri = "smb://nas/media", enabled = enabled, lastScanAt = lastScanAt)

    @Test
    fun sharesAreDueWhenNeverOrLongAgoScanned() {
        assertTrue(sharesDue(listOf(share(null)), now))
        assertTrue(sharesDue(listOf(share(now - STALE_AFTER_MS - 1)), now))
        assertFalse(sharesDue(listOf(share(now - 60_000)), now))
    }

    @Test
    fun disabledSharesAndLocalSourcesDontTriggerAScan() {
        assertFalse(sharesDue(listOf(share(null, enabled = false)), now))
        val local = SourceEntity(type = SourceType.MEDIA_STORE, name = "Device", uri = "mediastore", lastScanAt = null)
        assertFalse(sharesDue(listOf(local), now))
    }

    @Test
    fun onlyDroppedSharesAreRetriedAndOnlyAFewTimes() {
        assertEquals(Decision.SUCCESS, decide(listOf(ScanOutcome.DONE, ScanOutcome.SKIPPED), 0))
        assertEquals(Decision.SUCCESS, decide(listOf(ScanOutcome.FAILED), 0))
        assertEquals(Decision.RETRY, decide(listOf(ScanOutcome.DONE, ScanOutcome.NETWORK_ERROR), 0))
        assertEquals(Decision.RETRY, decide(listOf(ScanOutcome.NETWORK_ERROR), 1))
        assertEquals(Decision.SUCCESS, decide(listOf(ScanOutcome.NETWORK_ERROR), 2))
    }

    @Test
    fun newMusicMessageCountsOnlyAddedTracks() {
        assertNull(newMusicMessage(listOf(SourceScanResult("NAS", ScanOutcome.DONE), SourceScanResult("Phone", ScanOutcome.SKIPPED))))
        assertEquals(
            "1 new track in your library" to "From NAS",
            newMusicMessage(listOf(SourceScanResult("NAS", ScanOutcome.DONE, added = 1), SourceScanResult("Phone", ScanOutcome.DONE))),
        )
        assertEquals(
            "14 new tracks in your library" to "From NAS (12), Phone (2)",
            newMusicMessage(listOf(SourceScanResult("NAS", ScanOutcome.DONE, added = 12), SourceScanResult("Phone", ScanOutcome.DONE, added = 2))),
        )
    }
}
