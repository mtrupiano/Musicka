package com.mtrupiano.musicka.playback

import android.media.AudioFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class BitPerfectStatus(val label: String) {
    OFF("Off"),
    UNSUPPORTED_DEVICE("Not available on this output"),
    NO_MATCHING_FORMAT("DAC doesn't support this format"),
    ACTIVE("Bit-perfect"),
}

/** What the audio engine is actually doing, shown on the Now Playing screen. */
data class AudioPipelineState(
    val decoderName: String? = null,
    val inputMime: String? = null,
    val inputSampleRate: Int? = null,
    val inputChannels: Int? = null,
    val outputEncoding: Int? = null,
    val outputSampleRate: Int? = null,
    val offload: Boolean = false,
    val outputDevice: String? = null,
    val bitPerfect: BitPerfectStatus = BitPerfectStatus.OFF,
    val mixerFormat: String? = null,
    val underruns: Int = 0,
) {
    val outputDescription: String?
        get() {
            val enc = outputEncoding ?: return null
            val rate = outputSampleRate?.let { com.mtrupiano.musicka.data.scan.AudioFormats.formatSampleRate(it) }
            return listOfNotNull(encodingLabel(enc), rate, if (offload) "offload" else null).joinToString(" · ")
        }

    companion object {
        fun encodingLabel(encoding: Int): String = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> "16-bit PCM"
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24-bit PCM"
            AudioFormat.ENCODING_PCM_32BIT -> "32-bit PCM"
            AudioFormat.ENCODING_PCM_FLOAT -> "32-bit float"
            AudioFormat.ENCODING_PCM_8BIT -> "8-bit PCM"
            else -> "encoding $encoding"
        }
    }
}

class AudioPipeline {
    private val _state = MutableStateFlow(AudioPipelineState())
    val state: StateFlow<AudioPipelineState> = _state.asStateFlow()

    fun update(transform: (AudioPipelineState) -> AudioPipelineState) = _state.update(transform)
}
