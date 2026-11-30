package com.mtrupiano.musicka.playback

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import com.mtrupiano.musicka.data.SettingsRepository

/**
 * Asks Android 14+ for bit-perfect output to a connected USB DAC.
 *
 * With [AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT] the framework mixer is bypassed for
 * USAGE_MEDIA streams, so samples reach the DAC unmodified at the source's own sample rate (no
 * resampling to 48 kHz, no volume scaling, no system sounds mixed in). The mixer format must match
 * what ExoPlayer writes to AudioTrack, so we re-pick it whenever the input format changes and
 * correct it if the AudioTrack ExoPlayer actually opened differs from what we predicted.
 */
@OptIn(UnstableApi::class)
class BitPerfectController(
    context: Context,
    private val player: ExoPlayer,
    private val settings: SettingsRepository,
    private val pipeline: AudioPipeline,
) : AnalyticsListener {

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var appliedDevice: AudioDeviceInfo? = null
    private var appliedMixer: AudioMixerAttributes? = null
    private var lastFormat: Format? = null
    private var underruns = 0

    private val platformAttributes: android.media.AudioAttributes
        get() = player.audioAttributes.platformAudioAttributes

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = reapply()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            if (removedDevices.any { it.id == appliedDevice?.id }) {
                appliedDevice = null
                appliedMixer = null
            }
            reapply()
        }
    }

    fun start() {
        player.addAnalyticsListener(this)
        audioManager.registerAudioDeviceCallback(deviceCallback, handler)
        reapply()
    }

    fun release() {
        player.removeAnalyticsListener(this)
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        clear()
    }

    /** Re-evaluates after a settings or device change. */
    fun reapply() {
        val format = lastFormat
        if (format == null) {
            pipeline.update { it.copy(outputDevice = currentUsbDevice()?.productName?.toString() ?: it.outputDevice) }
            if (!settings.audio.value.bitPerfectUsb) clear()
            return
        }
        apply(format.sampleRate, format.channelCount, predictedEncoding(format))
    }

    override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
        lastFormat = format
        val isRaw = format.sampleMimeType == androidx.media3.common.MimeTypes.AUDIO_RAW
        pipeline.update { it.copy(decoderName = if (isRaw) "None (uncompressed PCM)" else it.decoderName, inputMime = format.sampleMimeType, inputSampleRate = format.sampleRate.takeIf { r -> r > 0 }, inputChannels = format.channelCount.takeIf { c -> c > 0 }) }
        apply(format.sampleRate, format.channelCount, predictedEncoding(format))
    }

    override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
        pipeline.update { it.copy(decoderName = decoderName) }
        // (Raw PCM never initialises a decoder; onAudioInputFormatChanged labels it instead.)
    }

    override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
        Log.i(TAG, "AudioTrack: encoding=${audioTrackConfig.encoding} rate=${audioTrackConfig.sampleRate} offload=${audioTrackConfig.offload} decoder=${pipeline.state.value.decoderName}")
        pipeline.update {
            it.copy(outputEncoding = audioTrackConfig.encoding, outputSampleRate = audioTrackConfig.sampleRate, offload = audioTrackConfig.offload)
        }
        val mixer = appliedMixer ?: return
        val f = mixer.format
        if (f.encoding != audioTrackConfig.encoding || f.sampleRate != audioTrackConfig.sampleRate) {
            // Our prediction was off (e.g. the platform decoder chose a different PCM encoding). Fix the mixer
            // to match what ExoPlayer actually writes; it takes effect when the output is re-opened.
            Log.i(TAG, "AudioTrack ${audioTrackConfig.encoding}@${audioTrackConfig.sampleRate} != mixer ${f.encoding}@${f.sampleRate}, re-applying")
            apply(audioTrackConfig.sampleRate, Integer.bitCount(audioTrackConfig.channelConfig), audioTrackConfig.encoding)
        }
    }

    override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
        underruns++
        pipeline.update { it.copy(underruns = underruns) }
    }

    /** ExoPlayer outputs float for >16-bit sources when float output is on, otherwise 16-bit PCM. */
    private fun predictedEncoding(format: Format): Int {
        val bits = when (format.pcmEncoding) {
            androidx.media3.common.C.ENCODING_PCM_24BIT, androidx.media3.common.C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
            androidx.media3.common.C.ENCODING_PCM_32BIT, androidx.media3.common.C.ENCODING_PCM_32BIT_BIG_ENDIAN,
            androidx.media3.common.C.ENCODING_PCM_FLOAT -> 32
            else -> player.currentMediaItem?.mediaMetadata?.extras?.getInt(MediaItemMapper.EXTRA_BITS_PER_SAMPLE) ?: 16
        }
        return if (bits > 16 && settings.audio.value.floatOutput) AudioFormat.ENCODING_PCM_FLOAT else AudioFormat.ENCODING_PCM_16BIT
    }

    private fun currentUsbDevice(): AudioDeviceInfo? =
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }

    private fun apply(sampleRate: Int, channelCount: Int, encoding: Int) {
        val device = currentUsbDevice()
        pipeline.update { it.copy(outputDevice = device?.productName?.toString()) }
        if (!settings.audio.value.bitPerfectUsb) {
            clear()
            pipeline.update { it.copy(bitPerfect = BitPerfectStatus.OFF, mixerFormat = null) }
            return
        }
        if (device == null || sampleRate <= 0) {
            clear()
            pipeline.update { it.copy(bitPerfect = BitPerfectStatus.UNSUPPORTED_DEVICE, mixerFormat = null) }
            return
        }
        val candidates = audioManager.getSupportedMixerAttributes(device)
            .filter { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }
            .filter { it.format.sampleRate == sampleRate }
            .filter { channelCount <= 0 || it.format.channelCount == channelCount }
        if (candidates.isEmpty()) {
            clear()
            pipeline.update {
                it.copy(
                    bitPerfect = if (audioManager.getSupportedMixerAttributes(device).any { m -> m.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT })
                        BitPerfectStatus.NO_MATCHING_FORMAT else BitPerfectStatus.UNSUPPORTED_DEVICE,
                    mixerFormat = null,
                )
            }
            return
        }
        val chosen = candidates.firstOrNull { it.format.encoding == encoding }
            ?: candidates.maxBy { encodingRank(it.format.encoding) }
        val current = appliedMixer
        if (appliedDevice?.id == device.id && current != null && current.format.sampleRate == chosen.format.sampleRate &&
            current.format.encoding == chosen.format.encoding && current.format.channelMask == chosen.format.channelMask
        ) return

        val ok = runCatching { audioManager.setPreferredMixerAttributes(platformAttributes, device, chosen) }
            .onFailure { Log.w(TAG, "setPreferredMixerAttributes failed", it) }
            .getOrDefault(false)
        if (ok) {
            appliedDevice = device
            appliedMixer = chosen
        }
        pipeline.update {
            it.copy(
                bitPerfect = if (ok) BitPerfectStatus.ACTIVE else BitPerfectStatus.UNSUPPORTED_DEVICE,
                mixerFormat = if (ok) "${AudioPipelineState.encodingLabel(chosen.format.encoding)} · ${chosen.format.sampleRate / 1000.0} kHz" else null,
            )
        }
    }

    private fun clear() {
        val device = appliedDevice ?: return
        runCatching { audioManager.clearPreferredMixerAttributes(platformAttributes, device) }
        appliedDevice = null
        appliedMixer = null
    }

    private fun encodingRank(encoding: Int) = when (encoding) {
        AudioFormat.ENCODING_PCM_FLOAT -> 4
        AudioFormat.ENCODING_PCM_32BIT -> 3
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 2
        AudioFormat.ENCODING_PCM_16BIT -> 1
        else -> 0
    }

    private companion object {
        const val TAG = "BitPerfect"
    }
}
