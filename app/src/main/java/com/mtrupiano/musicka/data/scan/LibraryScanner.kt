package com.mtrupiano.musicka.data.scan

import android.content.Context
import android.util.Log
import com.mtrupiano.musicka.data.db.MusickaDatabase
import com.mtrupiano.musicka.data.db.SourceEntity
import com.mtrupiano.musicka.data.db.SourceType
import com.mtrupiano.musicka.data.smb.SmbAuthException
import com.mtrupiano.musicka.data.smb.SmbConnectionManager
import com.mtrupiano.musicka.data.smb.SmbNetworkBlockedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

data class ScanState(
    val running: Boolean = false,
    val sourceName: String? = null,
    val phase: String? = null,
    val processed: Int = 0,
    val total: Int = 0,
)

/** How a source's scan ended. */
enum class ScanOutcome {
    DONE,

    /** Background only: not attempted because the share can't be reached safely now (e.g. away from home). */
    SKIPPED,

    /** The share couldn't be reached or dropped mid-scan; worth retrying later. */
    NETWORK_ERROR,
    FAILED,
}

/** One source's scan: how it ended and how many tracks it added (new files, not changed ones). */
data class SourceScanResult(val sourceName: String, val outcome: ScanOutcome, val added: Int = 0)

/**
 * Incremental library scanner. Lists each source, reads tags only for files that are new or whose
 * size/mtime changed, and removes tracks whose files disappeared.
 */
class LibraryScanner(
    private val context: Context,
    private val db: MusickaDatabase,
    private val smb: SmbConnectionManager,
    private val artwork: ArtworkStore,
    private val scope: CoroutineScope,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(ScanState())
    val state: StateFlow<ScanState> = _state.asStateFlow()

    private fun scannerFor(type: SourceType): SourceScanner = when (type) {
        SourceType.MEDIA_STORE -> MediaStoreScanner(context)
        SourceType.LOCAL_FOLDER -> SafScanner(context)
        SourceType.SMB -> SmbScanner(smb)
    }

    fun scanAll(includeNetwork: Boolean = true): Job = scope.launch {
        scanNow(background = false) { includeNetwork || it.type != SourceType.SMB }
    }

    fun scan(sourceId: Long): Job = scope.launch {
        val source = db.sourceDao().get(sourceId) ?: return@launch
        mutex.withLock { scanSource(source, background = false) }
    }

    /**
     * Scans the enabled sources matching [filter], one at a time, after any scan already running.
     *
     * With [background], a share that can't be signed in to safely right now (untrusted network, no local
     * network permission, credentials rejected earlier) is skipped without recording an error, since
     * being away from home is normal; and a scan cancelled by the system records nothing.
     */
    suspend fun scanNow(background: Boolean, filter: (SourceEntity) -> Boolean = { true }): List<SourceScanResult> {
        val sources = db.sourceDao().getAll().filter { it.enabled && filter(it) }
        return mutex.withLock { sources.map { scanSource(it, background) } }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun scanSource(source: SourceEntity, background: Boolean): SourceScanResult = withContext(Dispatchers.IO) {
        val scanner = scannerFor(source.type)
        val trackDao = db.trackDao()
        _state.value = ScanState(running = true, sourceName = source.name, phase = "Finding files")
        var error: String? = null
        var outcome = ScanOutcome.DONE
        var record = true
        val added = AtomicInteger()
        try {
            val listStart = System.nanoTime()
            val candidates = scanner.list(source) { n -> _state.update { it.copy(processed = n) } }
            Log.i(TAG, "Listed ${candidates.size} files in ${source.name} in ${(System.nanoTime() - listStart) / 1_000_000} ms")
            val existing = trackDao.getScanKeys(source.id).associateBy { it.uri }
            val changed = candidates.filter { c ->
                val e = existing[c.uri]
                e == null || e.incomplete || e.sizeBytes != c.sizeBytes || e.lastModified != c.lastModified
            }
            _state.update { it.copy(phase = "Reading tags", processed = 0, total = changed.size) }

            val art = ArtResolver(artwork, scanner)
            val counter = AtomicInteger()
            val failed = AtomicInteger()
            // Reset by every successful read; a long run of failures means the source itself is gone.
            val failedInARow = AtomicInteger()
            // SMB round-trips dominate, so read several files in parallel.
            val parallelism = if (source.type == SourceType.SMB) 6 else 4
            val io = Dispatchers.IO.limitedParallelism(parallelism)
            changed.chunked(BATCH).forEach { batch ->
                val tracks = coroutineScope {
                    batch.map { c ->
                        async(io) {
                            val track = try {
                                scanner.readTrack(source, c, art).also { failedInARow.set(0) }
                            } catch (e: Exception) {
                                // The share as a whole is off limits now (left the trusted network,
                                // password rejected): stop rather than fail file after file.
                                if (e is SmbNetworkBlockedException || e is SmbAuthException) throw e
                                // Not saved: an existing track keeps its old tags, and a new file is
                                // simply picked up by the next scan instead of being stored with no tags.
                                Log.w(TAG, "Tag read failed for ${c.uri}", e)
                                failed.incrementAndGet()
                                if (failedInARow.incrementAndGet() >= MAX_FAILURES_IN_A_ROW) {
                                    throw IOException("Lost access to ${source.name} while reading tags (${e.message}). Rescan to continue.", e)
                                }
                                null
                            }
                            _state.update { it.copy(processed = counter.incrementAndGet()) }
                            val prior = existing[c.uri]
                            if (track != null && prior != null) track.copy(id = prior.id, dateAdded = prior.dateAdded) else track
                        }
                    }.awaitAll().filterNotNull()
                }
                val (updates, inserts) = tracks.partition { it.id != 0L }
                if (inserts.isNotEmpty()) {
                    trackDao.insertAll(inserts)
                    added.addAndGet(inserts.size)
                }
                if (updates.isNotEmpty()) trackDao.updateAll(updates)
            }

            val present = candidates.mapTo(HashSet()) { it.uri }
            val removed = existing.values.filter { it.uri !in present }.map { it.id }
            removed.chunked(500).forEach { trackDao.deleteByIds(it) }
            failed.get().takeIf { it > 0 }?.let { n ->
                error = "$n ${if (n == 1) "file" else "files"} couldn't be read. Rescan to try again."
            }
        } catch (e: CancellationException) {
            error = "Cancelled"
            record = !background
            throw e
        } catch (e: SmbNetworkBlockedException) {
            Log.i(TAG, "Not scanning ${source.name}: ${e.message}")
            error = e.message
            outcome = if (background) ScanOutcome.SKIPPED else ScanOutcome.FAILED
            record = !background
        } catch (e: SmbAuthException) {
            // A fresh rejection is recorded either way; one remembered from before already was.
            Log.i(TAG, "Not scanning ${source.name}: ${e.message}")
            error = e.message
            outcome = if (background && e.remembered) ScanOutcome.SKIPPED else ScanOutcome.FAILED
            record = !(background && e.remembered)
        } catch (e: IOException) {
            Log.w(TAG, "Scan of ${source.name} failed", e)
            error = e.message ?: e.javaClass.simpleName
            outcome = if (source.type == SourceType.SMB) ScanOutcome.NETWORK_ERROR else ScanOutcome.FAILED
        } catch (e: Throwable) {
            // Includes Errors (e.g. OutOfMemoryError from a hostile file, StackOverflowError) so one bad
            // source can't crash the app.
            Log.e(TAG, "Scan of ${source.name} failed", e)
            error = e.message ?: e.javaClass.simpleName
            outcome = ScanOutcome.FAILED
        } finally {
            if (record) {
                withContext(NonCancellable) {
                    db.sourceDao().markScanned(source.id, System.currentTimeMillis(), error)
                }
            }
            _state.value = ScanState()
        }
        SourceScanResult(source.name, outcome, added.get())
    }

    private companion object {
        const val TAG = "LibraryScanner"
        const val BATCH = 100
        const val MAX_FAILURES_IN_A_ROW = 25
    }
}

