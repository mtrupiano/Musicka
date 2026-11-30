package com.mtrupiano.musicka.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.ListenableFuture
import com.mtrupiano.musicka.MainActivity
import com.mtrupiano.musicka.MusickaApp
import com.mtrupiano.musicka.data.AudioSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private val container by lazy { (application as MusickaApp).container }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private lateinit var bitPerfect: BitPerfectController
    private lateinit var queueStore: QueueStore
    private var saveJob: Job? = null

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
                )
            ) saveQueue()
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            android.util.Log.e("PlaybackService", "Playback error on ${player.currentMediaItem?.localConfiguration?.uri}", error)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            saveJob?.cancel()
            if (isPlaying) saveJob = scope.launch {
                while (isActive) {
                    delay(15_000)
                    saveQueue()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        queueStore = QueueStore(this)
        player = buildPlayer(container.settings.audio.value)
        session = MediaSession.Builder(this, player)
            .setCallback(SessionCallback())
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 0,
                    Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .build()
        restoreQueue()

        // Engine settings (decoder preference, float output) require a new ExoPlayer; swap it in place.
        scope.launch {
            container.settings.audio
                .map { it.preferFfmpeg to it.floatOutput }
                .distinctUntilChanged()
                .drop(1)
                .collect { rebuildPlayer() }
        }
        scope.launch {
            container.settings.audio.map { it.bitPerfectUsb }.distinctUntilChanged().drop(1).collect { bitPerfect.reapply() }
        }
    }

    private fun buildPlayer(settings: AudioSettings): ExoPlayer {
        val p = PlayerFactory.create(this, settings, container.smb)
        p.addListener(playerListener)
        bitPerfect = BitPerfectController(this, p, container.settings, container.audioPipeline).also { it.start() }
        return p
    }

    private fun rebuildPlayer() {
        val old = player
        val items = (0 until old.mediaItemCount).map { old.getMediaItemAt(it) }
        val index = old.currentMediaItemIndex
        val position = old.currentPosition
        val playWhenReady = old.playWhenReady
        val shuffle = old.shuffleModeEnabled
        val repeat = old.repeatMode

        bitPerfect.release()
        old.removeListener(playerListener)
        val fresh = buildPlayer(container.settings.audio.value)
        fresh.shuffleModeEnabled = shuffle
        fresh.repeatMode = repeat
        if (items.isNotEmpty()) {
            fresh.setMediaItems(items, index.coerceIn(0, items.lastIndex), position)
            fresh.prepare()
            fresh.playWhenReady = playWhenReady
        }
        player = fresh
        session.player = fresh
        old.release()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) pauseAllPlayersAndStopSelf()
    }

    override fun onDestroy() {
        saveQueue()
        scope.cancel()
        bitPerfect.release()
        session.release()
        player.release()
        super.onDestroy()
    }

    private fun saveQueue() {
        if (!::player.isInitialized) return
        val ids = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).mediaId.toLongOrNull() }
        queueStore.save(
            QueueStore.Saved(
                trackIds = ids,
                currentId = player.currentMediaItem?.mediaId?.toLongOrNull(),
                positionMs = player.currentPosition,
                shuffle = player.shuffleModeEnabled,
                repeatMode = player.repeatMode,
            )
        )
    }

    private suspend fun loadSavedQueue(): MediaSession.MediaItemsWithStartPosition? {
        val saved = queueStore.load() ?: return null
        val tracks = container.library.tracksByIds(saved.trackIds)
        if (tracks.isEmpty()) return null
        val index = tracks.indexOfFirst { it.id == saved.currentId }
        return MediaSession.MediaItemsWithStartPosition(
            tracks.map(MediaItemMapper::toMediaItem),
            index.coerceAtLeast(0),
            if (index >= 0) saved.positionMs else 0,
        )
    }

    /** Loads the last queue (paused) so the UI shows where the user left off. */
    private fun restoreQueue() {
        scope.launch {
            val restored = loadSavedQueue() ?: return@launch
            if (player.mediaItemCount > 0) return@launch
            queueStore.load()?.let {
                player.shuffleModeEnabled = it.shuffle
                player.repeatMode = it.repeatMode
            }
            player.setMediaItems(restored.mediaItems, restored.startIndex, restored.startPositionMs)
        }
    }

    private inner class SessionCallback : MediaSession.Callback {
        /** Items from controllers lose their URI; rebuild them from the library by media ID. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = scope.future {
            val missing = mediaItems.filter { it.localConfiguration == null }.mapNotNull { it.mediaId.toLongOrNull() }
            val resolved = container.library.tracksByIds(missing).associateBy { it.id.toString() }
            mediaItems.mapNotNull { item ->
                when {
                    item.localConfiguration != null -> item
                    resolved[item.mediaId] != null -> MediaItemMapper.toMediaItem(resolved.getValue(item.mediaId))
                    item.requestMetadata.mediaUri != null -> item.buildUpon().setUri(item.requestMetadata.mediaUri).build()
                    else -> null
                }
            }
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            loadSavedQueue() ?: throw UnsupportedOperationException("Nothing to resume")
        }
    }
}
