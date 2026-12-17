package com.mtrupiano.musicka.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry

private typealias ScreenChange = AnimatedContentTransitionScope<NavBackStackEntry>

private const val DURATION = 350
private const val TAB_DURATION = 250

/** Material's "emphasized decelerate"-like curve: quick to respond, gentle to settle. */
private val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val slide = tween<IntOffset>(DURATION, easing = Emphasized)
private val tabSlide = tween<IntOffset>(TAB_DURATION, easing = Emphasized)

/**
 * Picks how one screen replaces another, by how the two relate:
 * - opening something from a list slides it in from the side, and going back slides it out;
 * - an album opened from its cover or row expands out of it, and contracts back into it;
 * - the player slides up over everything, and back down;
 * - switching tabs shifts a little towards the tab chosen.
 */
class ScreenTransitions(private val tabs: List<String>) {
    /** 1 if the latest navigation switched to a tab further along the bar, -1 if further back, 0 if it wasn't a switch. */
    private var tabSwitch = 0

    /** Runs [navigate], which goes from tab [from] to tab [to]. */
    fun switchingTab(from: String, to: String, navigate: () -> Unit) {
        navigate()
        // After navigating, which reports the destination change that resets this.
        tabSwitch = tabs.indexOf(to).compareTo(tabs.indexOf(from))
    }

    fun onDestinationChanged() {
        tabSwitch = 0
    }

    fun enter(change: ScreenChange): EnterTransition = with(change) {
        when {
            targetState.isPlayer -> slideIntoContainer(SlideDirection.Up, slide)
            // "Go to album" from the player: the album appears as the player drops away.
            initialState.isPlayer -> fadeIn(tween(DURATION - 100, delayMillis = 100))
            tabSwitch != 0 -> tabEnter(tabSwitch)
            targetState.expandsFrom(initialState) -> fadeIn(tween(DURATION))
            else -> slideIntoContainer(SlideDirection.Start, slide)
        }
    }

    fun exit(change: ScreenChange): ExitTransition = with(change) {
        when {
            targetState.isPlayer -> stayPut()
            initialState.isPlayer -> slideOutOfContainer(SlideDirection.Down, slide)
            tabSwitch != 0 -> tabExit(tabSwitch)
            targetState.expandsFrom(initialState) -> stayPut()
            else -> slideOutOfContainer(SlideDirection.Start, slide) { it / 4 }
        }
    }

    /** [gesture]: a back swipe is in progress, so nothing has been navigated yet and [tabSwitch] is out of date. */
    fun popEnter(change: ScreenChange, gesture: Boolean = false): EnterTransition = with(change) {
        val tab = poppedTabSwitch(gesture)
        when {
            initialState.isPlayer || initialState.expandsFrom(targetState) -> EnterTransition.None
            tab != 0 -> tabEnter(tab)
            else -> slideIntoContainer(SlideDirection.End, slide) { it / 4 }
        }
    }

    fun popExit(change: ScreenChange, gesture: Boolean = false): ExitTransition = with(change) {
        val tab = poppedTabSwitch(gesture)
        when {
            initialState.isPlayer -> slideOutOfContainer(SlideDirection.Down, slide)
            initialState.expandsFrom(targetState) -> fadeOut(tween(DURATION))
            tab != 0 -> tabExit(tab)
            else -> slideOutOfContainer(SlideDirection.End, slide)
        }
    }

    /** Going back from one tab to another counts as a switch too. */
    private fun ScreenChange.poppedTabSwitch(gesture: Boolean): Int {
        if (!gesture && tabSwitch != 0) return tabSwitch
        val from = tabs.indexOf(initialState.destination.route)
        val to = tabs.indexOf(targetState.destination.route)
        return if (from < 0 || to < 0) 0 else to.compareTo(from)
    }

    private fun ScreenChange.tabEnter(direction: Int) =
        fadeIn(tween(TAB_DURATION - 50, delayMillis = 50)) + slideIntoContainer(towards(direction), tabSlide) { it / 8 }

    private fun ScreenChange.tabExit(direction: Int) =
        fadeOut(tween(100)) + slideOutOfContainer(towards(direction), tabSlide) { it / 8 }

    private fun towards(direction: Int) = if (direction > 0) SlideDirection.Start else SlideDirection.End

    /** Keeps the old screen in place under the new one until that has covered it. */
    private fun ScreenChange.stayPut() = ExitTransition.KeepUntilTransitionsFinished
}

private val NavBackStackEntry.isPlayer get() = destination.route == Routes.NOW_PLAYING

/** For an album opened from its cover or row: the back stack entry of the screen that was on. */
private val NavBackStackEntry.albumOrigin get() = arguments?.getString(Routes.ALBUM_ORIGIN)

private fun NavBackStackEntry.expandsFrom(origin: NavBackStackEntry) = albumOrigin == origin.id

/** What a screen needs to share elements with the one before or after it. */
@OptIn(ExperimentalSharedTransitionApi::class)
class ScreenScope(val shared: SharedTransitionScope, val visibility: AnimatedVisibilityScope, val entry: NavBackStackEntry)

val LocalScreenScope = staticCompositionLocalOf<ScreenScope?> { null }

/** Includes the origin so that an album only ever expands from the screen it was opened on. */
private data class AlbumBounds(val album: String, val albumArtist: String, val origin: String)

/** Marks an album's cover or row as what its screen expands from, if opened with this screen as its origin. */
@Composable
fun Modifier.expandsToAlbum(album: String, albumArtist: String): Modifier {
    val screen = LocalScreenScope.current ?: return this
    return albumBounds(
        screen,
        AlbumBounds(album, albumArtist, screen.entry.id),
        enter = fadeIn(tween(DURATION / 3)),
        exit = fadeOut(tween(DURATION / 2)),
        zIndex = 1f,
    ).background(MaterialTheme.colorScheme.background)
}

/**
 * Marks an album's screen as what its cover or row expands to. It's opaque whenever the cover fading over
 * it isn't, as otherwise the screen behind would show through.
 */
@Composable
fun Modifier.expandedFromAlbum(album: String, albumArtist: String): Modifier {
    val screen = LocalScreenScope.current ?: return this
    val origin = screen.entry.albumOrigin ?: return this
    return albumBounds(
        screen,
        AlbumBounds(album, albumArtist, origin),
        enter = EnterTransition.None,
        // Once the cover is opaque, so that the part of the screen still showing below it goes too.
        exit = fadeOut(tween(DURATION / 3, delayMillis = DURATION / 3)),
        zIndex = 0f,
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Modifier.albumBounds(
    screen: ScreenScope,
    key: AlbumBounds,
    enter: EnterTransition,
    exit: ExitTransition,
    zIndex: Float,
): Modifier = with(screen.shared) {
    sharedBounds(
        rememberSharedContentState(key),
        screen.visibility,
        enter = enter,
        exit = exit,
        boundsTransform = { _, _ -> tween(DURATION, easing = Emphasized) },
        resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
        zIndexInOverlay = zIndex,
        clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(12.dp)),
    )
}

/** Identifies the artwork within what [AlbumBounds] does. */
private data class AlbumArtBounds(val album: AlbumBounds)

/** Marks the artwork of an album's cover or row, which moves to where its screen has it marked with [albumArtOf]. */
@Composable
fun Modifier.albumArt(album: String, albumArtist: String): Modifier {
    val screen = LocalScreenScope.current ?: return this
    return artBounds(screen, AlbumBounds(album, albumArtist, screen.entry.id))
}

/** Marks the artwork on an album's screen. */
@Composable
fun Modifier.albumArtOf(album: String, albumArtist: String): Modifier {
    val screen = LocalScreenScope.current ?: return this
    val origin = screen.entry.albumOrigin ?: return this
    return artBounds(screen, AlbumBounds(album, albumArtist, origin))
}

/** The old artwork only goes once the new one, which may still be loading at first, has faded in. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Modifier.artBounds(screen: ScreenScope, album: AlbumBounds): Modifier = with(screen.shared) {
    sharedBounds(
        rememberSharedContentState(AlbumArtBounds(album)),
        screen.visibility,
        enter = fadeIn(tween(DURATION / 3, delayMillis = DURATION / 3)),
        exit = fadeOut(tween(DURATION / 3, delayMillis = DURATION * 2 / 3)),
        boundsTransform = { _, _ -> tween(DURATION, easing = Emphasized) },
        resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.Crop),
        zIndexInOverlay = 2f,
    )
}

/** The latest non-null [value], for content that's still collapsing after its data has gone. */
@Composable
fun <T : Any> rememberLastNonNull(value: T?): T? {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    @Suppress("UNCHECKED_CAST")
    return last[0] as T?
}
