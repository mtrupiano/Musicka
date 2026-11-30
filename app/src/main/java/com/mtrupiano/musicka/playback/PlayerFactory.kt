package com.mtrupiano.musicka.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import com.mtrupiano.musicka.data.AudioSettings
import com.mtrupiano.musicka.data.smb.SmbConnectionManager
import com.mtrupiano.musicka.data.smb.SmbDataSource
import com.mtrupiano.musicka.playback.aiff.AiffExtractor

@OptIn(UnstableApi::class)
object PlayerFactory {

    fun create(context: Context, settings: AudioSettings, smb: SmbConnectionManager): ExoPlayer {
        // FfmpegAudioRenderer (from the media3-ffmpeg-decoder artifact) is picked up by reflection.
        // PREFER puts it ahead of MediaCodec so every lossless format decodes at full precision with
        // the same code path; ON keeps it only as a fallback for formats the platform can't decode.
        val renderers = DefaultRenderersFactory(context)
            .setExtensionRendererMode(
                if (settings.preferFfmpeg) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
            )
            // >16-bit PCM is otherwise dithered down to 16-bit before reaching AudioTrack.
            .setEnableAudioFloatOutput(settings.floatOutput)

        val dataSources = DefaultDataSource.Factory(context, SmbDataSource.Factory(smb))
        val mediaSources = DefaultMediaSourceFactory(dataSources, MusickaExtractorsFactory())

        // Audio is small, so buffer generously to ride out Wi-Fi hiccups on network shares.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 60_000,
                /* maxBufferMs = */ 240_000,
                /* bufferForPlaybackMs = */ 1_000,
                /* bufferForPlaybackAfterRebufferMs = */ 5_000,
            )
            .setTargetBufferBytes(128 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        return ExoPlayer.Builder(context, renderers)
            .setMediaSourceFactory(mediaSources)
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
    }
}

/** Default Media3 extractors plus AIFF, which Media3 doesn't support. */
@OptIn(UnstableApi::class)
class MusickaExtractorsFactory : ExtractorsFactory {
    private val defaults = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)

    override fun createExtractors(): Array<Extractor> =
        arrayOf<Extractor>(AiffExtractor()) + defaults.createExtractors()

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        arrayOf<Extractor>(AiffExtractor()) + defaults.createExtractors(uri, responseHeaders)
}
