package com.mtrupiano.musicka.ui

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mtrupiano.musicka.AppContainer
import com.mtrupiano.musicka.MusickaApp
import com.mtrupiano.musicka.data.AudioSettings
import com.mtrupiano.musicka.data.LibraryFilter
import com.mtrupiano.musicka.data.ScanSettings
import com.mtrupiano.musicka.data.SongSort
import com.mtrupiano.musicka.data.db.SourceEntity
import com.mtrupiano.musicka.data.db.TrackEntity
import com.mtrupiano.musicka.data.smb.SmbCredentials
import com.mtrupiano.musicka.data.smb.SmbLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private fun CreationExtras.container(): AppContainer = (this[APPLICATION_KEY] as MusickaApp).container

object AppViewModels {
    val Factory: ViewModelProvider.Factory = viewModelFactory {
        initializer { LibraryViewModel(container()) }
        initializer { AlbumViewModel(container(), createSavedStateHandle()) }
        initializer { ArtistViewModel(container(), createSavedStateHandle()) }
        initializer { FolderViewModel(container(), createSavedStateHandle()) }
        initializer { PlaylistsViewModel(container()) }
        initializer { PlaylistDetailViewModel(container(), createSavedStateHandle()) }
        initializer { SearchViewModel(container()) }
        initializer { SourcesViewModel(container()) }
        initializer { SettingsViewModel(container()) }
    }
}

private fun <T> Flow<T>.stateIn(vm: ViewModel, initial: T): StateFlow<T> =
    stateIn(vm.viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class LibraryViewModel(c: AppContainer) : ViewModel() {
    val sort = MutableStateFlow(SongSort.TITLE)
    /** Text in the library's filter bar; applies to every tab. */
    val filter = MutableStateFlow("")

    // Clearing applies at once; typing waits for a short pause so each keystroke doesn't re-filter.
    private val activeFilter = filter.debounce { if (it.isBlank()) 0L else 150L }.distinctUntilChanged()

    private fun <T> Flow<List<T>>.filtered(fields: (T) -> List<String?>): StateFlow<List<T>?> =
        map { LibraryFilter.index(it, fields) }
            .combine(activeFilter) { index, query -> index.filter(query) }
            .flowOn(Dispatchers.Default)
            .stateIn(this@LibraryViewModel, null)

    /** Unfiltered song count, null while loading, to tell "empty library" apart from "no matches". */
    val librarySize = c.library.trackCount().stateIn(this, null)
    val songs = sort.flatMapLatest { c.library.songs(it) }.filtered { listOf(it.title, it.artist, it.album, it.albumArtist) }
    val albums = c.library.albums().filtered { listOf(it.album, it.albumArtist) }
    val artists = c.library.artists().filtered { listOf(it.name) }
    val folders = c.library.folders().filtered { listOf(it.folder, it.sourceName) }
    val scanState = c.scanner.state
}

class AlbumViewModel(c: AppContainer, handle: SavedStateHandle) : ViewModel() {
    val album: String = Uri.decode(handle.get<String>("album").orEmpty())
    val albumArtist: String = Uri.decode(handle.get<String>("albumArtist").orEmpty())
    val tracks = c.library.albumTracks(album, albumArtist).stateIn(this, null)
}

class ArtistViewModel(private val c: AppContainer, handle: SavedStateHandle) : ViewModel() {
    val name: String = Uri.decode(handle.get<String>("name").orEmpty())
    val albums = c.library.artistAlbums(name).stateIn(this, null)
    val tracks = c.library.artistTracks(name).stateIn(this, null)
    val albumGrid: StateFlow<Boolean> = c.settings.artistAlbumGrid
    fun setAlbumGrid(grid: Boolean) = c.settings.setArtistAlbumGrid(grid)
}

class FolderViewModel(c: AppContainer, handle: SavedStateHandle) : ViewModel() {
    val sourceId: Long = handle.get<String>("sourceId")?.toLongOrNull() ?: handle.get<Long>("sourceId") ?: 0
    val folder: String = Uri.decode(handle.get<String>("folder").orEmpty())
    val tracks = c.library.folderTracks(sourceId, folder).stateIn(this, null)
}

class PlaylistsViewModel(private val c: AppContainer) : ViewModel() {
    val playlists = c.playlists.playlists().stateIn(this, null)
    fun create(name: String, trackIds: List<Long> = emptyList()) = viewModelScope.launch { c.playlists.create(name, trackIds) }
    fun addTo(playlistId: Long, trackIds: List<Long>) = viewModelScope.launch { c.playlists.add(playlistId, trackIds) }
    fun delete(id: Long) = viewModelScope.launch { c.playlists.delete(id) }
}

class PlaylistDetailViewModel(private val c: AppContainer, handle: SavedStateHandle) : ViewModel() {
    val id: Long = handle.get<String>("id")?.toLongOrNull() ?: handle.get<Long>("id") ?: 0
    val playlist = c.playlists.playlist(id).stateIn(this, null)
    val tracks = c.playlists.tracks(id).stateIn(this, null)
    fun rename(name: String) = viewModelScope.launch { c.playlists.rename(id, name) }
    fun delete() = viewModelScope.launch { c.playlists.delete(id) }
    fun removeAt(position: Int) = viewModelScope.launch { c.playlists.removeAt(id, position) }
    fun move(from: Int, to: Int) = viewModelScope.launch { c.playlists.move(id, from, to) }
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class SearchViewModel(c: AppContainer) : ViewModel() {
    val query = MutableStateFlow("")
    val results: StateFlow<List<TrackEntity>> = query.debounce(200).flatMapLatest { q ->
        if (q.isBlank()) flowOf(emptyList()) else c.library.search(q.trim())
    }.stateIn(this, emptyList())
}

class SourcesViewModel(private val c: AppContainer) : ViewModel() {
    val sources = c.sources.sources().stateIn(this, null)
    val scanState = c.scanner.state

    fun addFolder(uri: Uri) = viewModelScope.launch {
        val id = c.sources.addFolder(uri)
        c.scanner.scan(id)
    }

    fun addDeviceMusic() = viewModelScope.launch {
        c.sources.ensureMediaStoreSource()?.let { c.scanner.scan(it) }
    }

    /** Tests a share. When editing, a blank password means "use the stored one". */
    suspend fun testSmb(location: SmbLocation, creds: SmbCredentials, editing: SourceEntity? = null): Result<Unit> = runCatching {
        val effective = if (editing != null && creds.password.isNullOrEmpty() && !creds.username.isNullOrBlank()) {
            creds.copy(password = c.sources.storedPassword(editing))
        } else creds
        c.sources.testSmb(location, effective)
    }

    fun updateSmb(source: SourceEntity, name: String, location: SmbLocation, creds: SmbCredentials) = viewModelScope.launch {
        if (c.sources.updateSmb(source, name, location, creds)) c.scanner.scan(source.id)
    }

    fun addSmb(name: String, location: SmbLocation, creds: SmbCredentials) = viewModelScope.launch {
        val id = c.sources.addSmb(name, location, creds)
        c.scanner.scan(id)
    }

    /** Each source's trusted networks, by source ID. */
    val trustedNetworks = c.sources.trustedNetworks().map { all -> all.groupBy { it.sourceId } }.stateIn(this, emptyMap())

    suspend fun currentNetwork() = c.sources.currentNetwork()
    suspend fun trustCurrentNetwork(source: SourceEntity): String? = c.sources.trustCurrentNetwork(source)
    fun untrustNetwork(source: SourceEntity, networkId: String) = viewModelScope.launch { c.sources.untrustNetwork(source, networkId) }
    fun forgetServerIdentity(source: SourceEntity) = viewModelScope.launch { c.sources.forgetServerIdentity(source) }

    fun rescan(source: SourceEntity) = c.scanner.scan(source.id)
    fun rescanAll() = c.scanner.scanAll()
    fun setEnabled(source: SourceEntity, enabled: Boolean) = viewModelScope.launch { c.sources.setEnabled(source, enabled) }
    fun remove(source: SourceEntity) = viewModelScope.launch { c.sources.remove(source) }
}

class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    val audio: StateFlow<AudioSettings> = c.settings.audio
    fun update(transform: (AudioSettings) -> AudioSettings) = c.settings.update(transform)

    val scan: StateFlow<ScanSettings> = c.settings.scan
    val nextScan: StateFlow<Long?> = c.backgroundScans.nextScan().stateIn(this, null)
    fun updateScan(transform: (ScanSettings) -> ScanSettings) {
        c.settings.updateScan(transform)
        c.backgroundScans.apply(c.settings.scan.value)
    }
}
