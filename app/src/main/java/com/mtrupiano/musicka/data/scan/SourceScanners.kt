package com.mtrupiano.musicka.data.scan

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.net.toUri
import com.hierynomus.msfscc.FileAttributes
import com.mtrupiano.musicka.data.db.SourceEntity
import com.mtrupiano.musicka.data.db.TrackEntity
import com.mtrupiano.musicka.data.smb.SmbConnectionManager
import com.mtrupiano.musicka.data.smb.SmbLocation
import com.mtrupiano.musicka.data.smb.SmbMediaDataSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** A file found while listing a source, before its tags are read. */
data class Candidate(
    val uri: String,
    val folder: String,
    val fileName: String,
    val sizeBytes: Long,
    val lastModified: Long,
    /** URI of a cover image sitting in the same directory, if any. */
    val folderArtUri: String? = null,
    /** Scanner-specific data, e.g. MediaStore columns. */
    val extra: Any? = null,
)

interface SourceScanner {
    /** Lists every playable file. [onProgress] gets a running count for the UI. */
    suspend fun list(source: SourceEntity, onProgress: (Int) -> Unit): List<Candidate>

    /** Reads tags for one file. Returned entity has id = 0 and the caller fills id/dateAdded. */
    fun readTrack(source: SourceEntity, candidate: Candidate, art: ArtResolver): TrackEntity

    /** Reads the raw bytes of a folder cover image. */
    fun readImage(uri: String): ByteArray?
}

/** Resolves and caches artwork for a scan run. */
class ArtResolver(private val store: ArtworkStore, private val scanner: SourceScanner) {
    private val folderCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun resolve(embedded: ByteArray?, folderArtUri: String?): String? {
        embedded?.let { bytes -> store.save(bytes)?.let { return it } }
        folderArtUri ?: return null
        folderCache[folderArtUri]?.let { return it.ifEmpty { null } }
        val saved = runCatching { scanner.readImage(folderArtUri)?.let(store::save) }.getOrNull()
        folderCache[folderArtUri] = saved.orEmpty()
        return saved
    }
}

internal fun buildTrack(source: SourceEntity, c: Candidate, tags: Tags, artworkUri: String?): TrackEntity {
    // Some taggers only fill in Album Artist; it's a better guess than "Unknown artist".
    val artist = tags.artist ?: tags.albumArtist ?: UNKNOWN_ARTIST
    return TrackEntity(
        sourceId = source.id,
        uri = c.uri,
        title = tags.title ?: c.fileName.substringBeforeLast('.'),
        artist = artist,
        album = tags.album ?: c.folder.substringAfterLast('/').ifBlank { UNKNOWN_ALBUM },
        albumArtist = tags.albumArtist ?: artist,
        genre = tags.genre,
        year = tags.year,
        trackNumber = tags.trackNumber,
        discNumber = tags.discNumber,
        durationMs = tags.durationMs,
        mimeType = tags.mimeType,
        container = AudioFormats.extensionOf(c.fileName),
        sampleRate = tags.sampleRate,
        bitsPerSample = tags.bitsPerSample,
        bitrate = tags.bitrate,
        sizeBytes = c.sizeBytes,
        lastModified = c.lastModified,
        artworkUri = artworkUri,
        folder = c.folder,
        fileName = c.fileName,
    )
}

const val UNKNOWN_ARTIST = "Unknown artist"

/** Deeper than any sane music library; stops runaway recursion through directory loops. */
private const val MAX_SCAN_DEPTH = 32
const val UNKNOWN_ALBUM = "Unknown album"

// ---------------------------------------------------------------------------------------------
// MediaStore: fast, already-indexed tags. We still probe each new file for sample rate/bit depth.
// ---------------------------------------------------------------------------------------------

class MediaStoreScanner(private val context: Context) : SourceScanner {

    private data class Row(
        val title: String?, val artist: String?, val album: String?, val albumArtist: String?,
        val genre: String?, val year: Int?, val track: Int?, val disc: Int?, val durationMs: Long,
        val mime: String?, val bitrate: Int?, val albumId: Long,
    )

    override suspend fun list(source: SourceEntity, onProgress: (Int) -> Unit): List<Candidate> {
        val out = ArrayList<Candidate>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED, MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ARTIST,
            MediaStore.Audio.Media.GENRE, MediaStore.Audio.Media.YEAR, MediaStore.Audio.Media.CD_TRACK_NUMBER,
            MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.DISC_NUMBER, MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.BITRATE, MediaStore.Audio.Media.ALBUM_ID,
        )
        context.contentResolver.query(
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
            projection,
            "${MediaStore.Audio.Media.IS_MUSIC} != 0",
            null,
            null,
        )?.use { c ->
            fun str(i: Int) = c.getString(i)?.trim()?.takeIf { it.isNotEmpty() && it != MediaStore.UNKNOWN_STRING }
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (!AudioFormats.isPlayable(name)) continue
                val id = c.getLong(0)
                val trackCol = if (c.isNull(12)) null else c.getInt(12)
                out += Candidate(
                    uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString(),
                    folder = (c.getString(2) ?: "").trim('/'),
                    fileName = name,
                    sizeBytes = c.getLong(3),
                    lastModified = c.getLong(4) * 1000,
                    extra = Row(
                        title = str(5), artist = str(6), album = str(7), albumArtist = str(8), genre = str(9),
                        year = if (c.isNull(10)) null else c.getInt(10).takeIf { it > 0 },
                        track = TagReader.parseLeadingInt(str(11)) ?: trackCol?.rem(1000)?.takeIf { it > 0 },
                        disc = TagReader.parseLeadingInt(str(13)) ?: trackCol?.div(1000)?.takeIf { it > 0 },
                        durationMs = c.getLong(14),
                        mime = str(15),
                        bitrate = if (c.isNull(16)) null else c.getInt(16),
                        albumId = c.getLong(17),
                    ),
                )
                if (out.size % 200 == 0) onProgress(out.size)
            }
        }
        return out
    }

    override fun readTrack(source: SourceEntity, candidate: Candidate, art: ArtResolver): TrackEntity {
        val row = candidate.extra as Row
        // MediaStore lacks sample rate and bit depth; probe the file for them (local, so cheap).
        val probed = runCatching {
            context.contentResolver.openFileDescriptor(candidate.uri.toUri(), "r")?.let { pfd ->
                FdMediaDataSource(pfd).use { TagReader.read(it, candidate.fileName) }
            }
        }.getOrNull()
        // MediaStore doesn't parse AIFF tags (it falls back to the file name), so trust our own reader there.
        val preferProbe = AudioFormats.extensionOf(candidate.fileName) in AudioFormats.AIFF_EXTENSIONS
        fun <T> pick(ms: T?, probe: T?): T? = if (preferProbe) probe ?: ms else ms ?: probe
        val tags = Tags(
            title = pick(row.title, probed?.title),
            artist = pick(row.artist, probed?.artist),
            album = pick(row.album, probed?.album),
            albumArtist = pick(row.albumArtist, probed?.albumArtist),
            genre = pick(row.genre, probed?.genre),
            year = pick(row.year, probed?.year),
            trackNumber = pick(row.track, probed?.trackNumber),
            discNumber = pick(row.disc, probed?.discNumber),
            durationMs = row.durationMs.takeIf { it > 0 } ?: probed?.durationMs ?: 0,
            mimeType = probed?.mimeType ?: row.mime,
            sampleRate = probed?.sampleRate,
            bitsPerSample = probed?.bitsPerSample,
            bitrate = row.bitrate ?: probed?.bitrate,
            picture = null,
        )
        val artwork = probed?.picture?.let { art.resolve(it, null) }
            ?: "content://media/external/audio/albumart/${row.albumId}"
        return buildTrack(source, candidate, tags, artwork)
    }

    override fun readImage(uri: String): ByteArray? =
        context.contentResolver.openInputStream(uri.toUri())?.use { it.readBytes() }
}

// ---------------------------------------------------------------------------------------------
// User-picked folder via the Storage Access Framework (also covers USB drives / SD cards).
// ---------------------------------------------------------------------------------------------

class SafScanner(private val context: Context) : SourceScanner {

    override suspend fun list(source: SourceEntity, onProgress: (Int) -> Unit): List<Candidate> {
        val tree = source.uri.toUri()
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val out = ArrayList<Candidate>()
        walk(tree, rootId, source.name, out, onProgress, depth = 0, visited = HashSet())
        return out
    }

    private fun walk(
        tree: Uri, docId: String, folder: String, out: MutableList<Candidate>, onProgress: (Int) -> Unit,
        depth: Int, visited: MutableSet<String>,
    ) {
        // Document IDs are unique per document, so a provider exposing a cycle is caught here.
        if (depth > MAX_SCAN_DEPTH || !visited.add(docId)) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        data class Entry(val id: String, val name: String, val mime: String, val size: Long, val modified: Long)
        val entries = ArrayList<Entry>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                entries += Entry(c.getString(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getLong(3), c.getLong(4))
            }
        }
        val cover = entries.filter { AudioFormats.coverRank(it.name) >= 0 }.minByOrNull { AudioFormats.coverRank(it.name) }
        val coverUri = cover?.let { DocumentsContract.buildDocumentUriUsingTree(tree, it.id).toString() }
        for (e in entries) {
            if (e.name.startsWith('.')) continue
            if (e.mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                walk(tree, e.id, "$folder/${e.name}", out, onProgress, depth + 1, visited)
            } else if (AudioFormats.isPlayable(e.name)) {
                out += Candidate(
                    uri = DocumentsContract.buildDocumentUriUsingTree(tree, e.id).toString(),
                    folder = folder,
                    fileName = e.name,
                    sizeBytes = e.size,
                    lastModified = e.modified,
                    folderArtUri = coverUri,
                )
                if (out.size % 100 == 0) onProgress(out.size)
            }
        }
    }

    override fun readTrack(source: SourceEntity, candidate: Candidate, art: ArtResolver): TrackEntity {
        val tags = context.contentResolver.openFileDescriptor(candidate.uri.toUri(), "r")?.let { pfd ->
            FdMediaDataSource(pfd).use { TagReader.read(it, candidate.fileName) }
        } ?: throw IOException("Cannot open ${candidate.fileName}")
        return buildTrack(source, candidate, tags, art.resolve(tags.picture, candidate.folderArtUri))
    }

    override fun readImage(uri: String): ByteArray? =
        context.contentResolver.openInputStream(uri.toUri())?.use { it.readBytes() }
}

// ---------------------------------------------------------------------------------------------
// SMB network share.
// ---------------------------------------------------------------------------------------------

class SmbScanner(private val manager: SmbConnectionManager) : SourceScanner {

    /**
     * Walks the share listing several folders at once: each listing is a network round trip, and one
     * SMB connection carries concurrent requests, so this is several times faster than one at a time.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override suspend fun list(source: SourceEntity, onProgress: (Int) -> Unit): List<Candidate> {
        val root = SmbLocation.parse(source.uri)
        val walk = Walk(Dispatchers.IO.limitedParallelism(LISTING_PARALLELISM), onProgress)
        return withContext(walk.io) { walk.listFolder(root, source.name, depth = 0) }
    }

    private class Walk(val io: CoroutineDispatcher, val onProgress: (Int) -> Unit) {
        val visited: MutableSet<Long> = ConcurrentHashMap.newKeySet()
        val found = AtomicInteger()
    }

    /**
     * Lists [dir] and, concurrently, its subfolders. Results keep the folder order a sequential walk gives.
     *
     * Servers can expose directory loops (a symlink or junction pointing at a parent). Directory reparse
     * points are skipped, directories already seen (by server file ID) aren't re-entered, and depth is
     * capped as a backstop for servers that present followed symlinks as plain directories with new IDs.
     */
    private suspend fun Walk.listFolder(dir: SmbLocation, folder: String, depth: Int): List<Candidate> {
        if (depth > MAX_SCAN_DEPTH) return emptyList()
        // A background scan can be stopped by the system at any point; don't keep walking a large share.
        currentCoroutineContext().ensureActive()
        val entries = manager.withRetry(dir) { it.list(dir.smbPath) }
            .filter { it.fileName != "." && it.fileName != ".." && !it.fileName.startsWith('.') }
        val cover = entries.filter { AudioFormats.coverRank(it.fileName) >= 0 }.minByOrNull { AudioFormats.coverRank(it.fileName) }
        val coverUri = cover?.let { dir.child(it.fileName).toUri().toString() }
        val out = ArrayList<Candidate>()
        val subfolders = ArrayList<Deferred<List<Candidate>>>()
        coroutineScope {
            for (e in entries) {
                val isDir = e.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L
                if (isDir) {
                    if (e.fileAttributes and FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT.value != 0L) continue
                    if (e.fileId != 0L && !visited.add(e.fileId)) continue
                    subfolders += async(io) { listFolder(dir.child(e.fileName), "$folder/${e.fileName}", depth + 1) }
                } else if (AudioFormats.isPlayable(e.fileName)) {
                    out += Candidate(
                        uri = dir.child(e.fileName).toUri().toString(),
                        folder = folder,
                        fileName = e.fileName,
                        sizeBytes = e.endOfFile,
                        lastModified = e.lastWriteTime.toEpochMillis(),
                        folderArtUri = coverUri,
                    )
                    found.incrementAndGet().let { n -> if (n % 50 == 0) onProgress(n) }
                }
            }
            subfolders.forEach { out += it.await() }
        }
        return out
    }

    override fun readTrack(source: SourceEntity, candidate: Candidate, art: ArtResolver): TrackEntity {
        val location = SmbLocation.parse(candidate.uri)
        val tags = SmbMediaDataSource(manager.openRead(location)).use { src ->
            TagReader.read(src, candidate.fileName).also { src.failure?.let { throw IOException("Couldn't read ${candidate.fileName}", it) } }
        }
        return buildTrack(source, candidate, tags, art.resolve(tags.picture, candidate.folderArtUri))
    }

    override fun readImage(uri: String): ByteArray? {
        val location = SmbLocation.parse(uri)
        return SmbMediaDataSource(manager.openRead(location)).use { src ->
            if (src.size > MAX_IMAGE_BYTES) null else src.readFully(0, src.size.toInt())
        }
    }

    private companion object {
        const val MAX_IMAGE_BYTES = 20L * 1024 * 1024
        /** Folder listings in flight at once. */
        const val LISTING_PARALLELISM = 8
    }
}
