package com.mtrupiano.musicka.playback

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.mtrupiano.musicka.data.db.TrackEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class NowPlaying(
    val mediaId: Long?,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUri: String?,
    val sampleRate: Int?,
    val bitsPerSample: Int?,
    val bitrate: Int?,
    val container: String?,
    val mimeType: String?,
)

data class PlayerUiState(
    val connected: Boolean = false,
    val nowPlaying: NowPlaying? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val queue: List<MediaItem> = emptyList(),
    val currentIndex: Int = -1,
    val error: String? = null,
)

/** UI-side handle to [PlaybackService] via a Media3 [MediaController]. */
class PlaybackConnection(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var ticker: Job? = null

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val queueChanged = events.contains(Player.EVENT_TIMELINE_CHANGED)
            refresh(player, refreshQueue = queueChanged)
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update { it.copy(error = error.cause?.message ?: error.message ?: error.errorCodeName) }
        }
    }

    fun connect() {
        if (future != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val f = MediaController.Builder(context, token).buildAsync()
        future = f
        scope.launch {
            val c = runCatching { f.await() }.getOrNull() ?: run { future = null; return@launch }
            controller = c
            c.addListener(listener)
            refresh(c, refreshQueue = true)
        }
    }

    fun disconnect() {
        ticker?.cancel()
        controller?.removeListener(listener)
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
        _state.update { it.copy(connected = false) }
    }

    private fun refresh(p: Player, refreshQueue: Boolean) {
        val item = p.currentMediaItem
        val md = item?.mediaMetadata
        val extras = md?.extras
        _state.update { s ->
            s.copy(
                connected = true,
                nowPlaying = item?.let {
                    NowPlaying(
                        mediaId = it.mediaId.toLongOrNull(),
                        title = md?.title?.toString() ?: "",
                        artist = md?.artist?.toString() ?: "",
                        album = md?.albumTitle?.toString() ?: "",
                        artworkUri = md?.artworkUri?.toString(),
                        sampleRate = extras?.getInt(MediaItemMapper.EXTRA_SAMPLE_RATE)?.takeIf { r -> r > 0 },
                        bitsPerSample = extras?.getInt(MediaItemMapper.EXTRA_BITS_PER_SAMPLE)?.takeIf { b -> b > 0 },
                        bitrate = extras?.getInt(MediaItemMapper.EXTRA_BITRATE)?.takeIf { b -> b > 0 },
                        container = extras?.getString(MediaItemMapper.EXTRA_CONTAINER),
                        mimeType = extras?.getString(MediaItemMapper.EXTRA_MIME),
                    )
                },
                isPlaying = p.isPlaying,
                isBuffering = p.playbackState == Player.STATE_BUFFERING,
                durationMs = p.duration.takeIf { it > 0 } ?: md?.durationMs ?: 0,
                shuffle = p.shuffleModeEnabled,
                repeatMode = p.repeatMode,
                queue = if (refreshQueue) (0 until p.mediaItemCount).map { p.getMediaItemAt(it) } else s.queue,
                currentIndex = p.currentMediaItemIndex,
                error = if (p.playerError == null) null else s.error,
            )
        }
        _positionMs.value = p.currentPosition
        ticker?.cancel()
        if (p.isPlaying) ticker = scope.launch {
            while (isActive) {
                _positionMs.value = p.currentPosition
                delay(250)
            }
        }
    }

    // ---- Commands ----

    fun play(tracks: List<TrackEntity>, startIndex: Int = 0, shuffle: Boolean = false) {
        val c = controller ?: return
        if (tracks.isEmpty()) return
        c.shuffleModeEnabled = shuffle
        val start = if (shuffle) tracks.indices.random() else startIndex.coerceIn(tracks.indices)
        c.setMediaItems(tracks.map(MediaItemMapper::toMediaItem), start, 0)
        c.prepare()
        c.play()
    }

    fun playNext(tracks: List<TrackEntity>) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return play(tracks)
        c.addMediaItems(c.currentMediaItemIndex + 1, tracks.map(MediaItemMapper::toMediaItem))
    }

    fun addToQueue(tracks: List<TrackEntity>) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return play(tracks)
        c.addMediaItems(tracks.map(MediaItemMapper::toMediaItem))
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
        } else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition(0)
            c.play()
        }
    }

    fun next() = controller?.seekToNext()
    fun previous() = controller?.seekToPrevious()
    fun seekTo(ms: Long) {
        controller?.seekTo(ms)
        _positionMs.value = ms
    }

    fun toggleShuffle() = controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }

    fun cycleRepeat() = controller?.let {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun skipToQueueIndex(index: Int) = controller?.let {
        it.seekToDefaultPosition(index)
        if (it.playbackState == Player.STATE_IDLE) it.prepare()
        it.play()
    }

    fun removeFromQueue(index: Int) = controller?.removeMediaItem(index)
    fun moveInQueue(from: Int, to: Int) = controller?.moveMediaItem(from, to)
    fun clearQueue() = controller?.clearMediaItems()
    fun dismissError() = _state.update { it.copy(error = null) }
}
