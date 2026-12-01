package com.mtrupiano.musicka.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.Normalizer
import kotlin.math.floor
import kotlin.math.roundToInt

/** Section letter for a label, for the drag bubble: its first letter with accents removed, or "#". */
fun sectionLetter(label: String?): String {
    val first = label?.trimStart()?.firstOrNull() ?: return "#"
    val base = Normalizer.normalize(first.toString(), Normalizer.Form.NFD).firstOrNull()?.uppercaseChar() ?: return "#"
    return if (base in 'A'..'Z') base.toString() else "#"
}

/** What the scrollbar needs from a lazy list or grid. */
interface FastScrollTarget {
    val totalItems: Int
    val visibleItems: Int
    /** Position of the top of the viewport in items, e.g. 12.5 = halfway through item 12. */
    val position: Float
    val isScrolling: Boolean
    suspend fun scrollTo(position: Float)
}

/**
 * Where the thumb sits and how big it is, as fractions of the track. Pure so it can be unit tested.
 * The thumb's height is the visible share of the list (with a minimum), and its offset is how far the
 * viewport is through the scrollable range.
 */
data class ThumbGeometry(val top: Float, val height: Float) {
    companion object {
        fun of(totalItems: Int, visibleItems: Int, position: Float, minHeight: Float): ThumbGeometry {
            if (totalItems <= 0) return ThumbGeometry(0f, 1f)
            val height = (visibleItems.toFloat() / totalItems).coerceIn(minHeight.coerceAtMost(1f), 1f)
            val scrollable = (totalItems - visibleItems).coerceAtLeast(1)
            val progress = (position / scrollable).coerceIn(0f, 1f)
            return ThumbGeometry(progress * (1f - height), height)
        }

        /** Inverse of [of]: the list position that puts the thumb's top at [thumbTop] (a track fraction). */
        fun positionFor(thumbTop: Float, thumbHeight: Float, totalItems: Int, visibleItems: Int): Float {
            val travel = (1f - thumbHeight).takeIf { it > 0f } ?: return 0f
            val progress = (thumbTop / travel).coerceIn(0f, 1f)
            return progress * (totalItems - visibleItems).coerceAtLeast(0)
        }
    }
}

/** Lists that fit in about two screens scroll fine by hand, so they get no scrollbar. */
private const val MIN_SCREENS = 2

/**
 * Draws a narrow scrollbar over the right edge of [content]. Dragging the thumb, or touching the track,
 * scrolls the list in proportion to the track's height. While dragging, [bubbleLabel] (given an item
 * index) can name the current section, e.g. its first letter, in a bubble beside the thumb.
 */
@Composable
fun FastScrollbar(
    target: FastScrollTarget,
    modifier: Modifier = Modifier,
    bubbleLabel: ((Int) -> String?)? = null,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentTarget by rememberUpdatedState(target)
    var trackHeight by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    // Thumb top while dragging, as a track fraction; follows the finger rather than the list.
    var dragTop by remember { mutableFloatStateOf(0f) }

    val minThumbPx = with(density) { MIN_THUMB.toPx() }
    // One state object for the lifetime of the scrollbar; it re-reads the track height itself, so lambdas
    // that captured it (gesture handler, offsets) never see a stale thumb size.
    val geometry by remember {
        derivedStateOf {
            val minThumb = minThumbPx / trackHeight.coerceAtLeast(1)
            ThumbGeometry.of(currentTarget.totalItems, currentTarget.visibleItems, currentTarget.position, minThumb)
        }
    }
    // Read only in the layout phase (offset lambdas) so scrolling doesn't recompose this composable.
    val thumbTop = { if (dragging) dragTop else geometry.top }
    val thumbHeight by remember { derivedStateOf { geometry.height } }
    val show by remember {
        derivedStateOf { currentTarget.totalItems > currentTarget.visibleItems * MIN_SCREENS && currentTarget.visibleItems > 0 }
    }

    // Full emphasis while scrolling or dragging, fading back to a faint hint shortly after.
    var active by remember { mutableStateOf(false) }
    val scrolling = target.isScrolling
    LaunchedEffect(scrolling, dragging) {
        if (scrolling || dragging) active = true else { delay(1_200); active = false }
    }
    val alpha by animateFloatAsState(if (active) 1f else 0.35f, label = "scrollbar alpha")
    val thumbWidth by animateDpAsState(if (dragging) 8.dp else 4.dp, label = "thumb width")

    Box(modifier) {
        content()
        if (!show) return@Box

        Box(
            Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .width(TOUCH_WIDTH)
                .padding(vertical = 4.dp)
                .onSizeChanged { trackHeight = it.height }
                .semantics { contentDescription = "Fast scroll" }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        val h = trackHeight.coerceAtLeast(1).toFloat()
                        val g = geometry
                        val y = down.position.y / h
                        // Grabbing the thumb keeps it under the finger where it was touched; touching the
                        // track elsewhere centers the thumb there.
                        val grab = if (y in g.top..(g.top + g.height)) y - g.top else g.height / 2
                        fun moveTo(fingerY: Float) {
                            dragTop = (fingerY / h - grab).coerceIn(0f, 1f - g.height)
                            val t = currentTarget
                            val pos = ThumbGeometry.positionFor(dragTop, g.height, t.totalItems, t.visibleItems)
                            scope.launch { t.scrollTo(pos) }
                        }
                        dragging = true
                        moveTo(down.position.y)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            moveTo(change.position.y)
                        }
                        dragging = false
                    }
                },
        ) {
            val trackPx = trackHeight.toFloat()
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 4.dp)
                    .offset { IntOffset(0, (thumbTop() * trackPx).roundToInt()) }
                    .width(thumbWidth)
                    .height(with(density) { (thumbHeight * trackPx).toDp() })
                    .alpha(alpha)
                    .clip(RoundedCornerShape(50))
                    .background(if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant),
            )
        }

        // Section bubble beside the thumb while dragging.
        val label = if (dragging) bubbleLabel?.invoke(target.position.roundToInt()) else null
        AnimatedVisibility(
            visible = label != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset {
                    val bubble = BUBBLE_SIZE.toPx()
                    val thumbCenter = 4.dp.toPx() + (thumbTop() + thumbHeight / 2) * trackHeight
                    IntOffset(-(TOUCH_WIDTH + 8.dp).roundToPx(), (thumbCenter - bubble / 2).roundToInt().coerceAtLeast(0))
                },
        ) {
            var shown by remember { mutableStateOf("") }
            if (label != null) shown = label
            Box(
                Modifier.size(BUBBLE_SIZE).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(shown, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

private val TOUCH_WIDTH = 20.dp
private val MIN_THUMB = 40.dp
private val BUBBLE_SIZE = 64.dp

private fun scrollParts(position: Float, firstItemSize: Int): Pair<Int, Int> {
    val index = floor(position).toInt().coerceAtLeast(0)
    return index to ((position - index) * firstItemSize).roundToInt()
}

@Composable
fun rememberFastScrollTarget(state: LazyListState): FastScrollTarget = remember(state) {
    object : FastScrollTarget {
        override val totalItems get() = state.layoutInfo.totalItemsCount
        override val visibleItems get() = state.layoutInfo.visibleItemsInfo.size
        override val position: Float
            get() {
                val first = state.layoutInfo.visibleItemsInfo.firstOrNull() ?: return 0f
                return state.firstVisibleItemIndex + state.firstVisibleItemScrollOffset.toFloat() / first.size.coerceAtLeast(1)
            }
        override val isScrolling get() = state.isScrollInProgress
        override suspend fun scrollTo(position: Float) {
            val size = state.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0
            val (index, offset) = scrollParts(position, size)
            state.scrollToItem(index, offset)
        }
    }
}

@Composable
fun rememberFastScrollTarget(state: LazyGridState): FastScrollTarget = remember(state) {
    object : FastScrollTarget {
        override val totalItems get() = state.layoutInfo.totalItemsCount
        override val visibleItems get() = state.layoutInfo.visibleItemsInfo.size
        // Grids scroll by row, so fractional positions within a row aren't meaningful; whole items suffice.
        override val position: Float get() = state.firstVisibleItemIndex.toFloat()
        override val isScrolling get() = state.isScrollInProgress
        override suspend fun scrollTo(position: Float) = state.scrollToItem(position.roundToInt().coerceAtLeast(0))
    }
}
