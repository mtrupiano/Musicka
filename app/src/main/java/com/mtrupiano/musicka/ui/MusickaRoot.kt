package com.mtrupiano.musicka.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mtrupiano.musicka.AppContainer
import com.mtrupiano.musicka.data.db.TrackEntity
import com.mtrupiano.musicka.ui.library.AlbumScreen
import com.mtrupiano.musicka.ui.library.ArtistScreen
import com.mtrupiano.musicka.ui.library.ArtistTracksScreen
import com.mtrupiano.musicka.ui.library.FolderScreen
import com.mtrupiano.musicka.ui.library.LibraryScreen
import com.mtrupiano.musicka.ui.player.MiniPlayer
import com.mtrupiano.musicka.ui.player.NowPlayingScreen
import com.mtrupiano.musicka.ui.playlists.AddToPlaylistDialog
import com.mtrupiano.musicka.ui.playlists.PlaylistScreen
import com.mtrupiano.musicka.ui.playlists.PlaylistsScreen
import com.mtrupiano.musicka.ui.search.SearchScreen
import com.mtrupiano.musicka.ui.settings.SettingsScreen
import com.mtrupiano.musicka.ui.sources.SourcesScreen
import kotlinx.coroutines.launch

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(Routes.LIBRARY, "Library", Icons.Filled.LibraryMusic),
    Tab(Routes.PLAYLISTS, "Playlists", Icons.AutoMirrored.Filled.QueueMusic),
    Tab(Routes.SEARCH, "Search", Icons.Filled.Search),
    Tab(Routes.SOURCES, "Sources", Icons.Filled.Storage),
    Tab(Routes.SETTINGS, "Settings", Icons.Filled.Settings),
)

@Composable
fun MusickaRoot(container: AppContainer) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val playerState by container.playback.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var addToPlaylist by remember { mutableStateOf<List<Long>?>(null) }
    // Detail screens (album, playlist…) keep the tab they were opened from highlighted.
    var lastTab by remember { mutableStateOf(Routes.LIBRARY) }
    LaunchedEffect(route) { if (tabs.any { it.route == route }) lastTab = route!! }

    val actions = remember(nav) {
        object : TrackActions {
            override fun play(tracks: List<TrackEntity>, startIndex: Int, shuffle: Boolean) =
                container.playback.play(tracks, startIndex, shuffle)

            override fun playNext(tracks: List<TrackEntity>) {
                container.playback.playNext(tracks)
                scope.launch { snackbar.showSnackbar(if (tracks.size == 1) "Playing next" else "${tracks.size} tracks playing next") }
            }

            override fun addToQueue(tracks: List<TrackEntity>) {
                container.playback.addToQueue(tracks)
                scope.launch { snackbar.showSnackbar(if (tracks.size == 1) "Added to queue" else "${tracks.size} tracks added to queue") }
            }

            override fun addToPlaylist(trackIds: List<Long>) {
                addToPlaylist = trackIds
            }

            override fun openAlbum(album: String, albumArtist: String) = nav.navigate(Routes.album(album, albumArtist))

            /** An artist whose tracks are all on one album opens as that album, unless it's already on screen. */
            override fun openArtist(name: String) {
                scope.launch {
                    val album = container.library.onlyAlbumOf(name)
                    val target = if (album != null && !nav.isShowingAlbum(album, name)) Routes.album(album, name) else Routes.artist(name)
                    nav.navigate(target) { launchSingleTop = true }
                }
            }
        }
    }

    LaunchedEffect(playerState.error) {
        playerState.error?.let {
            snackbar.showSnackbar("Playback error: $it")
            container.playback.dismissError()
        }
    }

    CompositionLocalProvider(LocalTrackActions provides actions) {
        val fullScreenPlayer = route == Routes.NOW_PLAYING
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                AnimatedVisibility(!fullScreenPlayer, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
                    Column {
                        if (playerState.nowPlaying != null) {
                            MiniPlayer(container.playback, onOpen = { nav.navigate(Routes.NOW_PLAYING) })
                        }
                        NavigationBar {
                            tabs.forEach { tab ->
                                val selected = tab.route == lastTab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = {
                                        // Re-tapping the current tab returns to its root (e.g. Album → Library),
                                        // keeping the root's own state such as the selected library tab.
                                        if (selected && nav.popBackStack(tab.route, inclusive = false)) return@NavigationBarItem
                                        nav.navigateToTab(tab.route)
                                    },
                                    icon = { Icon(tab.icon, contentDescription = null) },
                                    label = { Text(tab.label) },
                                )
                            }
                        }
                    }
                }
            },
        ) { padding ->
            NavHost(
                navController = nav,
                startDestination = Routes.LIBRARY,
                modifier = if (fullScreenPlayer) Modifier else Modifier.padding(bottom = padding.calculateBottomPadding()),
            ) {
                composable(Routes.LIBRARY) {
                    LibraryScreen(
                        viewModel(factory = AppViewModels.Factory),
                        onAlbum = { a -> nav.navigate(Routes.album(a.album, a.albumArtist)) },
                        onArtist = actions::openArtist,
                        onFolder = { f -> nav.navigate(Routes.folder(f.sourceId, f.folder)) },
                        onAddSources = { nav.navigateToTab(Routes.SOURCES) },
                    )
                }
                composable(Routes.ALBUM) { AlbumScreen(viewModel(factory = AppViewModels.Factory), playerState.nowPlaying?.mediaId, onBack = { nav.popBackStack() }) }
                composable(Routes.ARTIST) {
                    ArtistScreen(
                        viewModel(factory = AppViewModels.Factory),
                        onAllTracks = { name -> nav.navigate(Routes.artistTracks(name)) },
                        onAlbum = { a -> nav.navigate(Routes.album(a.album, a.albumArtist)) },
                        onBack = { nav.popBackStack() },
                    )
                }
                composable(Routes.ARTIST_TRACKS) {
                    ArtistTracksScreen(viewModel(factory = AppViewModels.Factory), playerState.nowPlaying?.mediaId, onBack = { nav.popBackStack() })
                }
                composable(Routes.FOLDER) { FolderScreen(viewModel(factory = AppViewModels.Factory), playerState.nowPlaying?.mediaId, onBack = { nav.popBackStack() }) }
                composable(Routes.PLAYLISTS) {
                    PlaylistsScreen(viewModel(factory = AppViewModels.Factory), onOpen = { nav.navigate(Routes.playlist(it)) })
                }
                composable(Routes.PLAYLIST) {
                    PlaylistScreen(viewModel(factory = AppViewModels.Factory), playerState.nowPlaying?.mediaId, onBack = { nav.popBackStack() })
                }
                composable(Routes.SEARCH) { SearchScreen(viewModel(factory = AppViewModels.Factory), playerState.nowPlaying?.mediaId) }
                composable(Routes.SOURCES) { SourcesScreen(viewModel(factory = AppViewModels.Factory)) }
                composable(Routes.SETTINGS) { SettingsScreen(viewModel(factory = AppViewModels.Factory)) }
                composable(Routes.NOW_PLAYING) {
                    NowPlayingScreen(
                        connection = container.playback,
                        pipeline = container.audioPipeline,
                        onBack = { nav.popBackStack() },
                        onOpenAlbum = { album, artist -> nav.popBackStack(); nav.navigate(Routes.album(album, artist)) },
                    )
                }
            }
        }

        addToPlaylist?.let { ids ->
            AddToPlaylistDialog(
                viewModel = viewModel(factory = AppViewModels.Factory),
                trackIds = ids,
                onDone = { message ->
                    addToPlaylist = null
                    if (message != null) scope.launch { snackbar.showSnackbar(message) }
                },
            )
        }
    }
}

private fun NavHostController.isShowingAlbum(album: String, albumArtist: String): Boolean {
    val entry = currentBackStackEntry?.takeIf { it.destination.route == Routes.ALBUM } ?: return false
    fun arg(name: String) = Uri.decode(entry.arguments?.getString(name).orEmpty())
    return arg("album") == album && arg("albumArtist") == albumArtist
}

private fun NavHostController.navigateToTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
