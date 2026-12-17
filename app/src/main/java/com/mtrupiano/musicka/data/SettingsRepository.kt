package com.mtrupiano.musicka.data

import android.content.Context
import androidx.core.content.edit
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

/** How often the library is rescanned in the background. */
enum class ScanInterval(val label: String, val hours: Long?) {
    OFF("Off", null),
    EVERY_6_HOURS("Every 6 hours", 6),
    DAILY("Daily", 24),
    WEEKLY("Weekly", 24 * 7),
}

data class ScanSettings(
    val interval: ScanInterval = ScanInterval.DAILY,
    /** Only while charging. */
    val chargingOnly: Boolean = false,
    /**
     * Only on unmetered networks. Off by default: reaching a home share over a VPN on mobile data is
     * the main way off-home scans happen, and incremental scans read little beyond directory listings.
     */
    val wifiOnly: Boolean = false,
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

    private val _scan = MutableStateFlow(loadScan())
    val scan: StateFlow<ScanSettings> = _scan.asStateFlow()

    private fun loadScan() = ScanSettings(
        interval = prefs.getString("scanInterval", null)
            ?.let { name -> ScanInterval.entries.firstOrNull { it.name == name } } ?: ScanInterval.DAILY,
        chargingOnly = prefs.getBoolean("scanChargingOnly", false),
        wifiOnly = prefs.getBoolean("scanWifiOnly", false),
    )

    fun updateScan(transform: (ScanSettings) -> ScanSettings) {
        val next = transform(_scan.value)
        prefs.edit {
            putString("scanInterval", next.interval.name)
            putBoolean("scanChargingOnly", next.chargingOnly)
            putBoolean("scanWifiOnly", next.wifiOnly)
        }
        _scan.value = next
    }

    private val _artistAlbumGrid = MutableStateFlow(prefs.getBoolean("artistAlbumGrid", false))
    /** Show an artist's albums as a grid of covers rather than a list. */
    val artistAlbumGrid: StateFlow<Boolean> = _artistAlbumGrid.asStateFlow()

    fun setArtistAlbumGrid(grid: Boolean) {
        prefs.edit { putBoolean("artistAlbumGrid", grid) }
        _artistAlbumGrid.value = grid
    }

    fun update(transform: (AudioSettings) -> AudioSettings) {
        val next = transform(_audio.value)
        prefs.edit {
            putBoolean("preferFfmpeg", next.preferFfmpeg)
            putBoolean("floatOutput", next.floatOutput)
            putBoolean("bitPerfectUsb", next.bitPerfectUsb)
        }
        _audio.value = next
    }
}
