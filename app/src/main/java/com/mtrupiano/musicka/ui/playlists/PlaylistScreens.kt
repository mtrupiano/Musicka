package com.mtrupiano.musicka.ui.playlists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mtrupiano.musicka.ui.LocalTrackActions
import com.mtrupiano.musicka.ui.PlaylistDetailViewModel
import com.mtrupiano.musicka.ui.PlaylistsViewModel
import com.mtrupiano.musicka.ui.components.FastScrollbar
import com.mtrupiano.musicka.ui.components.rememberFastScrollTarget
import com.mtrupiano.musicka.ui.components.sectionLetter
import com.mtrupiano.musicka.ui.components.Artwork
import com.mtrupiano.musicka.ui.components.EmptyState
import com.mtrupiano.musicka.ui.components.ExtraAction
import com.mtrupiano.musicka.ui.components.TrackRow
import com.mtrupiano.musicka.ui.components.countOf
import com.mtrupiano.musicka.ui.components.formatDuration
import com.mtrupiano.musicka.ui.library.DetailScaffold
import com.mtrupiano.musicka.ui.library.PlayShuffleRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistsScreen(vm: PlaylistsViewModel, onOpen: (Long) -> Unit) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    Scaffold(
        topBar = { TopAppBar(title = { Text("Playlists") }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { creating = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("New playlist") })
        },
    ) { padding ->
        val list = playlists
        when {
            list == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            list.isEmpty() -> EmptyState(Icons.AutoMirrored.Filled.QueueMusic, "No playlists", Modifier.padding(padding), "Create one, or use “Add to playlist…” on any track.")
            else -> {
                val listState = rememberLazyListState()
                FastScrollbar(rememberFastScrollTarget(listState), Modifier.fillMaxSize().padding(padding), { i -> list.getOrNull(i)?.let { sectionLetter(it.name) } }) {
                    LazyColumn(Modifier.fillMaxSize(), state = listState) {
                        items(list, key = { it.id }) { p ->
                            ListItem(
                                headlineContent = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text("${countOf(p.trackCount, "track")} · ${formatDuration(p.durationMs)}") },
                                leadingContent = { Artwork(p.artworkUri, Modifier.size(48.dp), placeholder = Icons.AutoMirrored.Filled.QueueMusic) },
                                modifier = Modifier.clickable { onOpen(p.id) },
                            )
                        }
                    }
                }
            }
        }
    }
    if (creating) {
        NameDialog(title = "New playlist", initial = "", onDismiss = { creating = false }) { name ->
            vm.create(name)
            creating = false
        }
    }
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun PlaylistScreen(vm: PlaylistDetailViewModel, currentId: Long?, onBack: () -> Unit) {
    val playlist by vm.playlist.collectAsStateWithLifecycle()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val actions = LocalTrackActions.current
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    DetailScaffold(
        title = playlist?.name ?: "",
        onBack = onBack,
        actions = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; renaming = true })
                    DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; confirmDelete = true })
                }
            }
        },
    ) {
        val list = tracks ?: return@DetailScaffold
        val plain = list.map { it.track }
        if (list.isEmpty()) {
            EmptyState(Icons.AutoMirrored.Filled.QueueMusic, "Empty playlist", body = "Use “Add to playlist…” from any track's menu.")
            return@DetailScaffold
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item { PlayShuffleRow(plain) }
            itemsIndexed(list, key = { _, e -> e.entryId }) { i, e ->
                TrackRow(
                    e.track,
                    onClick = { actions.play(plain, i) },
                    isCurrent = e.track.id == currentId,
                    extraActions = buildList {
                        if (i > 0) add(ExtraAction("Move up", Icons.Filled.KeyboardArrowUp) { vm.move(i, i - 1) })
                        if (i < list.lastIndex) add(ExtraAction("Move down", Icons.Filled.KeyboardArrowDown) { vm.move(i, i + 1) })
                        add(ExtraAction("Remove from playlist", Icons.Filled.Delete) { vm.removeAt(i) })
                    },
                )
            }
        }
    }

    if (renaming) {
        NameDialog("Rename playlist", playlist?.name.orEmpty(), onDismiss = { renaming = false }) {
            vm.rename(it)
            renaming = false
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete “${playlist?.name}”?") },
            text = { Text("The tracks stay in your library.") },
            confirmButton = { TextButton(onClick = { vm.delete(); confirmDelete = false; onBack() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun AddToPlaylistDialog(viewModel: PlaylistsViewModel, trackIds: List<Long>, onDone: (String?) -> Unit) {
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    var newName by remember { mutableStateOf("") }
    val noun = if (trackIds.size == 1) "track" else "${trackIds.size} tracks"
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text("Add $noun to playlist") },
        text = {
            Column {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    items(playlists.orEmpty(), key = { it.id }) { p ->
                        ListItem(
                            headlineContent = { Text(p.name) },
                            supportingContent = { Text(countOf(p.trackCount, "track")) },
                            modifier = Modifier.clickable {
                                viewModel.addTo(p.id, trackIds)
                                onDone("Added to ${p.name}")
                            },
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                OutlinedTextField(newName, { newName = it }, label = { Text("New playlist") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = newName.isNotBlank(), onClick = {
                viewModel.create(newName, trackIds)
                onDone("Created ${newName.trim()}")
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
}
