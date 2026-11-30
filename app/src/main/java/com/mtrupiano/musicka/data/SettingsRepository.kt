package com.mtrupiano.musicka.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AudioSettings(
    /** Use FFmpeg decoders ahead of the platform's MediaCodec ones (consistent, full-precision output). */
    val preferFfmpeg: Boolean = true,
    /** Output decoded audio as 32-bit float so >16-bit sources aren't truncated. */
    val floatOutput: Boolean = true,
    /** On Android 14+, ask the audio framework for bit-perfect output to USB DACs. */
    val bitPerfectUsb: Boolean = true,
)

class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _audio = MutableStateFlow(load())
    val audio: StateFlow<AudioSettings> = _audio.asStateFlow()

    private fun load() = AudioSettings(
        preferFfmpeg = prefs.getBoolean("preferFfmpeg", true),
        floatOutput = prefs.getBoolean("floatOutput", true),
        bitPerfectUsb = prefs.getBoolean("bitPerfectUsb", true),
    )

    fun update(transform: (AudioSettings) -> AudioSettings) {
        val next = transform(_audio.value)
        prefs.edit()
            .putBoolean("preferFfmpeg", next.preferFfmpeg)
            .putBoolean("floatOutput", next.floatOutput)
            .putBoolean("bitPerfectUsb", next.bitPerfectUsb)
            .apply()
        _audio.value = next
    }
}
