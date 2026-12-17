package com.mtrupiano.musicka.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mtrupiano.musicka.data.SongSort
import com.mtrupiano.musicka.data.db.AlbumSummary
import com.mtrupiano.musicka.data.db.ArtistSummary
import com.mtrupiano.musicka.data.db.FolderSummary
import com.mtrupiano.musicka.data.db.TrackEntity
import com.mtrupiano.musicka.data.scan.ScanState
import com.mtrupiano.musicka.ui.AlbumViewModel
import com.mtrupiano.musicka.ui.ArtistViewModel
import com.mtrupiano.musicka.ui.FolderViewModel
import com.mtrupiano.musicka.ui.LibraryViewModel
import com.mtrupiano.musicka.ui.LocalTrackActions
import com.mtrupiano.musicka.ui.albumArt
import com.mtrupiano.musicka.ui.albumArtOf
import com.mtrupiano.musicka.ui.components.rememberCoverColors
import com.mtrupiano.musicka.ui.expandedFromAlbum
import com.mtrupiano.musicka.ui.expandsToAlbum
import com.mtrupiano.musicka.ui.rememberLastNonNull
import com.mtrupiano.musicka.ui.components.FastScrollbar
import com.mtrupiano.musicka.ui.components.rememberFastScrollTarget
import com.mtrupiano.musicka.ui.components.sectionLetter
import com.mtrupiano.musicka.ui.components.Artwork
import com.mtrupiano.musicka.ui.components.EmptyState
import com.mtrupiano.musicka.ui.components.TrackRow
import com.mtrupiano.musicka.ui.components.countOf
import com.mtrupiano.musicka.ui.components.formatDuration
import kotlinx.coroutines.launch

private val libraryTabs = listOf("Songs", "Albums", "Artists", "Folders")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    vm: LibraryViewModel,
    onAlbum: (AlbumSummary) -> Unit,
    onArtist: (String) -> Unit,
    onFolder: (FolderSummary) -> Unit,
    onAddSources: () -> Unit,
) {
    val pager = rememberPagerState { libraryTabs.size }
    val scope = rememberCoroutineScope()
    val scan by vm.scanState.collectAsStateWithLifecycle()
    val songs by vm.songs.collectAsStateWithLifecycle()
    val librarySize by vm.librarySize.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = {
            FilterField(filter, onChange = { vm.filter.value = it }, placeholder = "Filter library", modifier = Modifier.padding(end = 16.dp))
        })
        ScanBanner(scan)
        PrimaryTabRow(selectedTabIndex = pager.currentPage) {
            libraryTabs.forEachIndexed { i, label ->
                Tab(selected = pager.currentPage == i, onClick = { scope.launch { pager.animateScrollToPage(i) } }, text = { Text(label) })
            }
        }
        if (librarySize == 0 && !scan.running) {
            EmptyState(Icons.Filled.LibraryMusic, "No music yet", body = "Add your device's music, a folder, or a network share.") {
                Button(onClick = onAddSources) { Text("Add sources") }
            }
            return@Column
        }
        HorizontalPager(pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
            when (page) {
                0 -> SongsTab(vm, songs, filter)
                1 -> AlbumsTab(vm, filter, onAlbum)
                2 -> ArtistsTab(vm, filter, onArtist)
                3 -> FoldersTab(vm, filter, onFolder)
            }
        }
    }
}

@Composable
fun ScanBanner(scan: ScanState) {
    val shown = rememberLastNonNull(scan.takeIf { it.running })
    AnimatedVisibility(scan.running, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        shown?.let { ScanProgress(it) }
    }
}

@Composable
private fun ScanProgress(scan: ScanState) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        val progress = when {
            scan.total > 0 -> "${scan.phase.orEmpty()} ${scan.processed} / ${scan.total}"
            scan.processed > 0 -> "${countOf(scan.processed, "file")} found"
            else -> scan.phase.orEmpty()
        }
        Text(
            "${scan.sourceName.orEmpty()}: $progress",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (scan.total > 0) {
            LinearProgressIndicator(progress = { scan.processed.toFloat() / scan.total }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    }
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

/**
 * Scrolls to the top when [results] change because [filter] changed. Not on first composition (coming
 * back from a detail screen keeps the saved position), and only once the new results have arrived, since
 * lazy lists otherwise keep the old first item in view if it's still in the filtered list.
 */
@Composable
private fun ScrollToTopOnNewResults(results: List<*>, filter: String, scrollToTop: suspend () -> Unit) {
    var appliedFilter by rememberSaveable { mutableStateOf(filter) }
    LaunchedEffect(results) {
        if (filter != appliedFilter) {
            appliedFilter = filter
            scrollToTop()
        }
    }
}

@Composable
private fun NoMatches(filter: String) =
    EmptyState(Icons.Filled.SearchOff, "No matches for “${filter.trim()}”")

/** Compact pill-shaped text field for filtering a list in place. */
@Composable
fun FilterField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        modifier = modifier.fillMaxWidth().height(48.dp),
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    inner()
                }
                if (value.isNotEmpty()) {
                    IconButton(onClick = { onChange(""); focus.clearFocus() }) { Icon(Icons.Filled.Close, contentDescription = "Clear filter") }
                }
            }
        },
    )
}

@Composable
private fun SongsTab(vm: LibraryViewModel, songs: List<TrackEntity>?, filter: String) {
    val actions = LocalTrackActions.current
    val sort by vm.sort.collectAsStateWithLifecycle()
    var sortMenu by remember { mutableStateOf(false) }
    if (songs == null) return Loading()
    val listState = rememberLazyListState()
    ScrollToTopOnNewResults(songs, filter) { listState.scrollToItem(0) }
    // Index 0 is the shuffle/sort header, so song i is list item i + 1.
    val bubble: ((Int) -> String?)? = when (sort) {
        SongSort.TITLE -> { i -> songs.getOrNull(i - 1)?.let { sectionLetter(it.title) } }
        SongSort.ARTIST -> { i -> songs.getOrNull(i - 1)?.let { sectionLetter(it.artist) } }
        SongSort.ALBUM -> { i -> songs.getOrNull(i - 1)?.let { sectionLetter(it.album) } }
        SongSort.RECENT -> null
    }
    FastScrollbar(rememberFastScrollTarget(listState), Modifier.fillMaxSize(), bubble) {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { actions.play(songs, shuffle = true) }) {
                        Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Shuffle ${songs.size}")
                    }
                    Spacer(Modifier.weight(1f))
                    Box {
                        TextButton(onClick = { sortMenu = true }) {
                            Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(sort.label)
                        }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            SongSort.entries.forEach { s ->
                                DropdownMenuItem(text = { Text(s.label) }, onClick = { vm.sort.value = s; sortMenu = false })
                            }
                        }
                    }
                }
            }
            itemsIndexed(songs, key = { _, t -> t.id }) { i, t ->
                TrackRow(t, onClick = { actions.play(songs, i) })
            }
            if (songs.isEmpty() && filter.isNotBlank()) item { NoMatches(filter) }
        }
    }
}

@Composable
private fun AlbumsTab(vm: LibraryViewModel, filter: String, onAlbum: (AlbumSummary) -> Unit) {
    val albums by vm.albums.collectAsStateWithLifecycle()
    val list = albums ?: return Loading()
    if (list.isEmpty() && filter.isNotBlank()) return NoMatches(filter)
    val gridState = rememberLazyGridState()
    ScrollToTopOnNewResults(list, filter) { gridState.scrollToItem(0) }
    FastScrollbar(rememberFastScrollTarget(gridState), Modifier.fillMaxSize(), { i -> list.getOrNull(i)?.let { sectionLetter(it.album) } }) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(160.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(list, key = { "${it.album}\u0000${it.albumArtist}" }) { a -> AlbumTile(a) { onAlbum(a) } }
        }
    }
}

@Composable
fun AlbumTile(
    album: AlbumSummary,
    modifier: Modifier = Modifier,
    subtitle: String = listOfNotNull(album.albumArtist, album.year?.toString()).joinToString(" · "),
    onClick: () -> Unit,
) {
    Column(modifier.expandsToAlbum(album.album, album.albumArtist).clickable(onClick = onClick)) {
        Artwork(album.artworkUri, Modifier.fillMaxWidth().aspectRatio(1f).albumArt(album.album, album.albumArtist), corner = 12.dp, placeholder = Icons.Filled.Album)
        Spacer(Modifier.height(8.dp))
        Text(album.album, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ArtistsTab(vm: LibraryViewModel, filter: String, onArtist: (String) -> Unit) {
    val artists by vm.artists.collectAsStateWithLifecycle()
    val list = artists ?: return Loading()
    if (list.isEmpty() && filter.isNotBlank()) return NoMatches(filter)
    val listState = rememberLazyListState()
    ScrollToTopOnNewResults(list, filter) { listState.scrollToItem(0) }
    FastScrollbar(rememberFastScrollTarget(listState), Modifier.fillMaxSize(), { i -> list.getOrNull(i)?.let { sectionLetter(it.name) } }) {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(list, key = ArtistSummary::name) { a ->
                ListItem(
                    headlineContent = { Text(a.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text("${countOf(a.albumCount, "album")} · ${countOf(a.trackCount, "track")}") },
                    leadingContent = { Artwork(a.artworkUri, Modifier.size(48.dp), corner = 24.dp, placeholder = Icons.Filled.Person) },
                    modifier = Modifier.clickable { onArtist(a.name) },
                )
            }
        }
    }
}

@Composable
private fun FoldersTab(vm: LibraryViewModel, filter: String, onFolder: (FolderSummary) -> Unit) {
    val folders by vm.folders.collectAsStateWithLifecycle()
    val list = folders ?: return Loading()
    if (list.isEmpty() && filter.isNotBlank()) return NoMatches(filter)
    val listState = rememberLazyListState()
    ScrollToTopOnNewResults(list, filter) { listState.scrollToItem(0) }
    // Folders are ordered by source and path, not by the name shown, so a letter bubble would mislead.
    FastScrollbar(rememberFastScrollTarget(listState), Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(list, key = { "${it.sourceId}/${it.folder}" }) { f ->
                // Folder paths normally start with the source's name already.
                val path = if (f.folder.startsWith(f.sourceName)) f.folder else "${f.sourceName}/${f.folder}"
                ListItem(
                    headlineContent = { Text(f.folder.substringAfterLast('/').ifEmpty { f.folder.ifEmpty { "/" } }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text("${countOf(f.trackCount, "track")} · $path", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingContent = { Icon(Icons.Filled.Folder, contentDescription = null) },
                    modifier = Modifier.clickable { onFolder(f) },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Detail screens
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
    titleMaxLines: Int = 1,
    content: @Composable () -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(title, maxLines = titleMaxLines, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            actions = { actions() },
        )
        content()
    }
}

@Composable
fun PlayShuffleRow(tracks: List<TrackEntity>) {
    val actions = LocalTrackActions.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = { actions.play(tracks) }, modifier = Modifier.weight(1f), enabled = tracks.isNotEmpty()) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Play")
        }
        FilledTonalButton(onClick = { actions.play(tracks, shuffle = true) }, modifier = Modifier.weight(1f), enabled = tracks.isNotEmpty()) {
            Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Shuffle")
        }
    }
}

@Composable
fun AlbumScreen(vm: AlbumViewModel, currentId: Long?, onBack: () -> Unit) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    // The same pick as AlbumSummary's, so the cover matches the one the album was opened from.
    val cover = tracks?.mapNotNull { it.artworkUri }?.maxOrNull()
    val colors = rememberCoverColors(cover)
    val background = MaterialTheme.colorScheme.background
    MaterialTheme(colors.scheme) {
        Column(
            Modifier.expandedFromAlbum(vm.album, vm.albumArtist)
                .fillMaxSize()
                .background(background)
                .drawBehind { drawRect(Brush.verticalGradient(listOf(colors.tint, background), endY = ALBUM_TINT_HEIGHT.toPx())) },
        ) {
            AlbumHeader(vm.album, vm.albumArtist, tracks, cover, onBack)
            tracks?.let { AlbumTracks(it, currentId) } ?: Loading()
        }
    }
}

/** Roughly down to the first track, so that the track list is on a plain background. */
private val ALBUM_TINT_HEIGHT = 220.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlbumHeader(album: String, albumArtist: String, tracks: List<TrackEntity>?, cover: String?, onBack: () -> Unit) {
    val actions = LocalTrackActions.current
    Row(
        Modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets).padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        Spacer(Modifier.width(4.dp))
        Box(Modifier.size(72.dp).albumArtOf(album, albumArtist)) {
            // Empty until it's known whether there is a cover, rather than flashing a placeholder.
            if (tracks != null) Artwork(cover, Modifier.fillMaxSize(), placeholder = Icons.Filled.Album)
        }
        Column(Modifier.padding(start = 16.dp)) {
            Text(album, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            Text(
                albumArtist,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { actions.openArtist(albumArtist) }.padding(vertical = 2.dp),
            )
            Text(
                tracks?.let { list ->
                    listOfNotNull(list.firstNotNullOfOrNull { it.year }?.toString(), countOf(list.size, "track"), formatDuration(list.sumOf { it.durationMs })).joinToString(" · ")
                }.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AlbumTracks(list: List<TrackEntity>, currentId: Long?) {
    val actions = LocalTrackActions.current
    val multiDisc = list.mapNotNull { it.discNumber }.distinct().size > 1
    LazyColumn(Modifier.fillMaxSize()) {
        item { PlayShuffleRow(list) }
        list.forEachIndexed { i, t ->
            if (multiDisc && (i == 0 || list[i - 1].discNumber != t.discNumber)) {
                item(key = "disc-${t.discNumber}") {
                    Text("Disc ${t.discNumber ?: "?"}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
                }
            }
            item(key = t.id) {
                TrackRow(t, onClick = { actions.play(list, i) }, showArtwork = false, leadingNumber = t.trackNumber ?: (i + 1), isCurrent = t.id == currentId, showAlbumLinks = false)
            }
        }
    }
}

/** An artist's albums, oldest first, as a list or a grid of covers, under an entry that opens all of their tracks. */
@Composable
fun ArtistScreen(vm: ArtistViewModel, onAllTracks: (String) -> Unit, onAlbum: (AlbumSummary) -> Unit, onBack: () -> Unit) {
    val albums by vm.albums.collectAsStateWithLifecycle()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val grid by vm.albumGrid.collectAsStateWithLifecycle()
    DetailScaffold(
        vm.name,
        onBack,
        actions = {
            IconButton(onClick = { vm.setAlbumGrid(!grid) }) {
                if (grid) Icon(Icons.AutoMirrored.Filled.ViewList, contentDescription = "Show albums as a list")
                else Icon(Icons.Filled.GridView, contentDescription = "Show albums as a grid")
            }
        },
    ) {
        val albumList = albums ?: return@DetailScaffold Loading()
        val trackCount = tracks?.size ?: return@DetailScaffold Loading()
        if (grid) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(160.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "all-tracks", span = { GridItemSpan(maxLineSpan) }) {
                    // The grid already insets its items, so this row brings no side padding of its own.
                    Row(Modifier.fillMaxWidth().clickable { onAllTracks(vm.name) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AllTracksArtwork()
                        Column(Modifier.padding(start = 16.dp)) {
                            Text("All tracks", style = MaterialTheme.typography.bodyLarge)
                            Text(countOf(trackCount, "track"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                items(albumList, key = { "album:${it.album}" }) { a -> AlbumTile(a, subtitle = albumDetails(a)) { onAlbum(a) } }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                item(key = "all-tracks") {
                    ListItem(
                        headlineContent = { Text("All tracks") },
                        supportingContent = { Text(countOf(trackCount, "track")) },
                        leadingContent = { AllTracksArtwork() },
                        modifier = Modifier.clickable { onAllTracks(vm.name) },
                    )
                }
                items(albumList, key = { "album:${it.album}" }) { a ->
                    ListItem(
                        headlineContent = { Text(a.album, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(albumDetails(a)) },
                        leadingContent = { Artwork(a.artworkUri, Modifier.size(56.dp).albumArt(a.album, a.albumArtist), placeholder = Icons.Filled.Album) },
                        modifier = Modifier.expandsToAlbum(a.album, a.albumArtist).clickable { onAlbum(a) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AllTracksArtwork() = Artwork(null, Modifier.size(56.dp), placeholder = Icons.Filled.LibraryMusic)

/** "2018 · 10 tracks", for where the artist is already on screen. */
private fun albumDetails(a: AlbumSummary) = listOfNotNull(a.year?.toString(), countOf(a.trackCount, "track")).joinToString(" · ")

@Composable
fun ArtistTracksScreen(vm: ArtistViewModel, currentId: Long?, onBack: () -> Unit) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val actions = LocalTrackActions.current
    DetailScaffold("All tracks", onBack) {
        val list = tracks ?: return@DetailScaffold Loading()
        LazyColumn(Modifier.fillMaxSize()) {
            item { PlayShuffleRow(list) }
            itemsIndexed(list, key = { _, t -> t.id }) { i, t ->
                TrackRow(t, onClick = { actions.play(list, i) }, isCurrent = t.id == currentId)
            }
        }
    }
}

@Composable
fun FolderScreen(vm: FolderViewModel, currentId: Long?, onBack: () -> Unit) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val actions = LocalTrackActions.current
    DetailScaffold(vm.folder.substringAfterLast('/').ifEmpty { vm.folder }, onBack) {
        val list = tracks ?: return@DetailScaffold Loading()
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Text(vm.folder, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
                PlayShuffleRow(list)
            }
            itemsIndexed(list, key = { _, t -> t.id }) { i, t ->
                TrackRow(t, onClick = { actions.play(list, i) }, isCurrent = t.id == currentId)
            }
        }
    }
}
