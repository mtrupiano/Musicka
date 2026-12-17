package com.mtrupiano.musicka.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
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

@OptIn(ExperimentalSharedTransitionApi::class)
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

    val transitions = remember { ScreenTransitions(tabs.map { it.route }) }
    DisposableEffect(nav) {
        val listener = NavController.OnDestinationChangedListener { _, _, _ -> transitions.onDestinationChanged() }
        nav.addOnDestinationChangedListener(listener)
        onDispose { nav.removeOnDestinationChangedListener(listener) }
    }
    fun goToTab(tab: String) {
        transitions.switchingTab(lastTab, tab) { nav.navigateToTab(tab) }
        lastTab = tab
    }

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
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            BottomBarBehind(
                bar = {
                    // Out of reach of screen readers while the player covers it.
                    Column(if (fullScreenPlayer) Modifier.clearAndSetSemantics {} else Modifier) {
                        AnimatedVisibility(
                            playerState.nowPlaying != null,
                            enter = expandVertically(expandFrom = Alignment.Top),
                            exit = shrinkVertically(shrinkTowards = Alignment.Top),
                        ) {
                            MiniPlayer(container.playback, onOpen = { nav.navigate(Routes.NOW_PLAYING) { launchSingleTop = true } })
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
                                        goToTab(tab.route)
                                    },
                                    icon = { Icon(tab.icon, contentDescription = null) },
                                    label = { Text(tab.label) },
                                )
                            }
                        }
                    }
                },
            ) { barHeight ->
                // Read through a state, since the NavHost rebuilds its graph if what its builder captures changes.
                val currentBarHeight by rememberUpdatedState(barHeight)
                SharedTransitionLayout {
                    val shared = this
                    NavHost(
                        navController = nav,
                        startDestination = Routes.LIBRARY,
                        modifier = Modifier.fillMaxSize(),
                        enterTransition = { transitions.enter(this) },
                        exitTransition = { transitions.exit(this) },
                        popEnterTransition = { transitions.popEnter(this) },
                        popExitTransition = { transitions.popExit(this) },
                        predictivePopEnterTransition = { transitions.popEnter(this, gesture = true) },
                        predictivePopExitTransition = { transitions.popExit(this, gesture = true) },
                    ) {
                        fun screen(route: String, content: @Composable (NavBackStackEntry) -> Unit) =
                            screen(route, shared, bottomPadding = { if (route == Routes.NOW_PLAYING) 0.dp else currentBarHeight }, content)

                        screen(Routes.LIBRARY) { entry ->
                            LibraryScreen(
                                viewModel(factory = AppViewModels.Factory),
                                onAlbum = { a -> nav.navigate(Routes.album(a.album, a.albumArtist, origin = entry.id)) },
                                onArtist = actions::openArtist,
                                onFolder = { f -> nav.navigate(Routes.folder(f.sourceId, f.folder)) },
                                onAddSources = { goToTab(Routes.SOURCES) },
                            )
                        }
                        screen(Routes.ALBUM) { AlbumScreen(viewModel(factory = AppViewModels.Factory), playerState.nowPlaying?.mediaId, onBack = { nav.popBackStack() }) }
                        screen(Routes.ARTIST) { entry ->
                            ArtistScreen(
                                viewModel(factory = AppViewModels.Factory),
                                onAllTracks = { name -> nav.navigate(Routes.artistTracks(name)) },
                                onAlbum = { a -> nav.navigate(Routes.album(a.album, a.albumArtist, origin = entry.id)) },
                                onBack = { nav.popBackStack() },
                            )
                        }
                        screen(Routes.ARTIST_TRACKS) {
                            ArtistTracksScreen(viewModel(factory = AppViewModels.Factory), playerState.nowPlaying?.mediaId, onBack = { nav.popBackStack() })
                        }
                        screen(Routes.FOLDER) { FolderScreen(viewModel(factory = AppViewModels.Factory), playerState.nowPlaying?.mediaId, onBack = { nav.popBackStack() }) }
                        screen(Routes.PLAYLISTS) {
                            PlaylistsScreen(viewModel(factory = AppViewModels.Factory), onOpen = { nav.navigate(Routes.playlist(it)) })
                        }
                        screen(Routes.PLAYLIST) {
                            PlaylistScreen(viewModel(factory = AppViewModels.Factory), playerState.nowPlaying?.mediaId, onBack = { nav.popBackStack() })
                        }
                        screen(Routes.SEARCH) { SearchScreen(viewModel(factory = AppViewModels.Factory), playerState.nowPlaying?.mediaId) }
                        screen(Routes.SOURCES) { SourcesScreen(viewModel(factory = AppViewModels.Factory)) }
                        screen(Routes.SETTINGS) { SettingsScreen(viewModel(factory = AppViewModels.Factory)) }
                        screen(Routes.NOW_PLAYING) {
                            NowPlayingScreen(
                                connection = container.playback,
                                pipeline = container.audioPipeline,
                                onBack = { nav.popBackStack() },
                                onOpenAlbum = { album, artist -> nav.popBackStack(); nav.navigate(Routes.album(album, artist)) },
                            )
                        }
                    }
                }
                SnackbarHost(
                    snackbar,
                    Modifier.align(Alignment.BottomCenter).then(if (fullScreenPlayer) Modifier.navigationBarsPadding() else Modifier.padding(bottom = barHeight)),
                )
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

/**
 * A destination with an opaque background, so that screens can slide over each other, which ends above
 * the bottom bar.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
private fun NavGraphBuilder.screen(
    route: String,
    shared: SharedTransitionScope,
    bottomPadding: () -> Dp,
    content: @Composable (NavBackStackEntry) -> Unit,
) {
    val arguments = if (route == Routes.ALBUM) listOf(navArgument(Routes.ALBUM_ORIGIN) { type = NavType.StringType; nullable = true }) else emptyList()
    composable(route, arguments) { entry ->
        val visibility: AnimatedContentScope = this
        CompositionLocalProvider(LocalScreenScope provides remember(shared, visibility, entry) { ScreenScope(shared, visibility, entry) }) {
            // Albums draw their own background, as it has to grow with them out of the cover.
            val background = if (route == Routes.ALBUM) Modifier else Modifier.background(MaterialTheme.colorScheme.background)
            Box(Modifier.fillMaxSize().padding(bottom = bottomPadding()).then(background)) { content(entry) }
        }
    }
}

/**
 * Like a Scaffold's bottom bar, but drawn behind [content], which gets the bar's height and leaves that
 * much space free. The player can then slide over the bar, and reveal it again during a back swipe.
 */
@Composable
private fun BottomBarBehind(bar: @Composable () -> Unit, content: @Composable BoxScope.(barHeight: Dp) -> Unit) {
    SubcomposeLayout(Modifier.fillMaxSize()) { constraints ->
        val bars = subcompose("bar", bar).map { it.measure(constraints.copy(minHeight = 0)) }
        val barHeight = bars.maxOfOrNull { it.height } ?: 0
        val contents = subcompose("content") { Box(Modifier.fillMaxSize()) { content(barHeight.toDp()) } }.map { it.measure(constraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            bars.forEach { it.place(0, constraints.maxHeight - barHeight) }
            contents.forEach { it.place(0, 0) }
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
