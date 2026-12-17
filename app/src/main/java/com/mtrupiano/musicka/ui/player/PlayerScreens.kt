package com.mtrupiano.musicka.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.mtrupiano.musicka.data.scan.AudioFormats
import com.mtrupiano.musicka.playback.AudioPipeline
import com.mtrupiano.musicka.playback.BitPerfectStatus
import com.mtrupiano.musicka.playback.PlaybackConnection
import com.mtrupiano.musicka.ui.components.Artwork
import com.mtrupiano.musicka.ui.components.HiResBadge
import com.mtrupiano.musicka.ui.components.formatDuration
import com.mtrupiano.musicka.ui.rememberLastNonNull

@Composable
fun MiniPlayer(connection: PlaybackConnection, onOpen: () -> Unit) {
    val state by connection.state.collectAsStateWithLifecycle()
    val position by connection.positionMs.collectAsStateWithLifecycle()
    // Stays filled in while the bar collapses after the queue is cleared.
    val np = rememberLastNonNull(state.nowPlaying) ?: return
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column {
            LinearProgressIndicator(
                progress = { if (state.durationMs > 0) (position.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                drawStopIndicator = {},
            )
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(np.artworkUri, Modifier.size(44.dp), corner = 6.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(np.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(np.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                PlayPauseButton(state.isPlaying, state.isBuffering, onClick = connection::togglePlayPause)
                IconButton(onClick = { connection.next() }) { Icon(Icons.Filled.SkipNext, contentDescription = "Next") }
            }
        }
    }
}

@Composable
private fun PlayPauseButton(isPlaying: Boolean, isBuffering: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Box(contentAlignment = Alignment.Center) {
            if (isBuffering) CircularProgressIndicator(Modifier.size(36.dp), strokeWidth = 2.dp)
            Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (isPlaying) "Pause" else "Play")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    connection: PlaybackConnection,
    pipeline: AudioPipeline,
    onBack: () -> Unit,
    onOpenAlbum: (album: String, albumArtist: String) -> Unit,
) {
    val state by connection.state.collectAsStateWithLifecycle()
    val position by connection.positionMs.collectAsStateWithLifecycle()
    val audio by pipeline.state.collectAsStateWithLifecycle()
    var showQueue by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    var scrubbing by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(state.nowPlaying) { if (state.connected && state.nowPlaying == null) onBack() }
    val np = state.nowPlaying ?: return

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Close") }
                Spacer(Modifier.weight(1f))
                Text("Now playing", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { showQueue = true }) { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Queue") }
            }
            Spacer(Modifier.height(16.dp))
            Artwork(np.artworkUri, Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(1f), corner = 16.dp)
            Spacer(Modifier.height(24.dp))
            Text(np.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(
                listOf(np.artist, np.album).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable {
                    val item = state.queue.getOrNull(state.currentIndex)?.mediaMetadata
                    onOpenAlbum(np.album, item?.albumArtist?.toString() ?: np.artist)
                },
            )
            Spacer(Modifier.height(12.dp))
            FormatChip(
                text = AudioFormats.describe(np.container, np.mimeType, np.sampleRate, np.bitsPerSample, np.bitrate),
                hiRes = AudioFormats.isHiRes(np.sampleRate, np.bitsPerSample),
                bitPerfect = audio.bitPerfect == BitPerfectStatus.ACTIVE,
                onClick = { showDetails = !showDetails },
            )
            AnimatedVisibility(showDetails) { SignalPath(audio) }

            Spacer(Modifier.height(16.dp))
            val duration = state.durationMs.coerceAtLeast(1)
            Slider(
                value = scrubbing ?: (position.toFloat() / duration).coerceIn(0f, 1f),
                onValueChange = { scrubbing = it },
                onValueChangeFinished = {
                    scrubbing?.let { connection.seekTo((it * duration).toLong()) }
                    scrubbing = null
                },
            )
            Row(Modifier.fillMaxWidth()) {
                Text(formatDuration(scrubbing?.let { (it * duration).toLong() } ?: position), style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.weight(1f))
                Text(formatDuration(state.durationMs), style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { connection.toggleShuffle() }) {
                    Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle", tint = activeTint(state.shuffle))
                }
                IconButton(onClick = { connection.previous() }, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(36.dp))
                }
                FilledIconButton(onClick = connection::togglePlayPause, modifier = Modifier.size(72.dp), colors = IconButtonDefaults.filledIconButtonColors()) {
                    if (state.isBuffering) CircularProgressIndicator(Modifier.size(64.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Icon(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = "Play/pause", modifier = Modifier.size(40.dp))
                }
                IconButton(onClick = { connection.next() }, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next", modifier = Modifier.size(36.dp))
                }
                IconButton(onClick = { connection.cycleRepeat() }) {
                    Icon(
                        if (state.repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                        contentDescription = "Repeat",
                        tint = activeTint(state.repeatMode != Player.REPEAT_MODE_OFF),
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showQueue) {
        ModalBottomSheet(onDismissRequest = { showQueue = false }) {
            QueueSheet(connection)
        }
    }
}

@Composable
private fun activeTint(active: Boolean): Color =
    if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant

@Composable
private fun FormatChip(text: String, hiRes: Boolean, bitPerfect: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text, style = MaterialTheme.typography.labelLarge)
            if (hiRes) HiResBadge(96_000, 24)
            if (bitPerfect) Text("Bit-perfect", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SignalPath(audio: com.mtrupiano.musicka.playback.AudioPipelineState) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Signal path", style = MaterialTheme.typography.titleSmall)
            DetailRow("Decoder", audio.decoderName ?: "—")
            DetailRow("Source", listOfNotNull(audio.inputMime, audio.inputSampleRate?.let { AudioFormats.formatSampleRate(it) }, audio.inputChannels?.let { "${it}ch" }).joinToString(" · ").ifEmpty { "—" })
            DetailRow("Output format", audio.outputDescription ?: "—")
            DetailRow("Output device", audio.outputDevice ?: "Device speaker / default")
            DetailRow("Bit-perfect", audio.bitPerfect.label + (audio.mixerFormat?.let { " ($it)" } ?: ""))
            if (audio.underruns > 0) DetailRow("Underruns", audio.underruns.toString())
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.4f))
        Text(value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.6f))
    }
}

@Composable
private fun QueueSheet(connection: PlaybackConnection) {
    val state by connection.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = state.currentIndex.coerceAtLeast(0))
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Queue · ${state.queue.size}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { connection.clearQueue() }) { Text("Clear") }
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
            itemsIndexed(state.queue, key = { i, item -> "$i-${item.mediaId}" }) { index, item ->
                val current = index == state.currentIndex
                Row(
                    Modifier.fillMaxWidth().clickable { connection.skipToQueueIndex(index) }.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(item.mediaMetadata.artworkUri?.toString(), Modifier.size(40.dp), corner = 4.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(
                            item.mediaMetadata.title?.toString() ?: "",
                            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(item.mediaMetadata.artist?.toString() ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { connection.moveInQueue(index, index - 1) }, enabled = index > 0) {
                        Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move up")
                    }
                    IconButton(onClick = { connection.moveInQueue(index, index + 1) }, enabled = index < state.queue.lastIndex) {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move down")
                    }
                    IconButton(onClick = { connection.removeFromQueue(index) }) { Icon(Icons.Filled.Close, contentDescription = "Remove") }
                }
            }
        }
    }
}
