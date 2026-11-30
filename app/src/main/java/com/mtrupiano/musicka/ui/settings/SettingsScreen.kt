package com.mtrupiano.musicka.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mtrupiano.musicka.data.scan.AudioFormats
import com.mtrupiano.musicka.ui.SettingsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: SettingsViewModel) {
    val audio by vm.audio.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Settings") })
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SectionHeader("Audio quality")
            ToggleRow(
                "Bit-perfect USB output",
                "Bypass Android's mixer and resampler when a USB DAC is connected, so it receives the file's original samples at the native sample rate. Android 14+; the DAC has to support the format. System sounds are muted on the DAC while this is active.",
                audio.bitPerfectUsb,
            ) { v -> vm.update { it.copy(bitPerfectUsb = v) } }
            ToggleRow(
                "High-resolution output",
                "Send 24-bit and 32-bit sources to the audio system as 32-bit float instead of truncating them to 16-bit. Float holds 24-bit samples exactly.",
                audio.floatOutput,
            ) { v -> vm.update { it.copy(floatOutput = v) } }
            ToggleRow(
                "Prefer FFmpeg decoders",
                "Decode FLAC, ALAC, MP3, Vorbis, Opus and others with the built-in FFmpeg library instead of the phone's decoders. Output is consistent and keeps full bit depth on every device.",
                audio.preferFfmpeg,
            ) { v -> vm.update { it.copy(preferFfmpeg = v) } }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("Supported formats")
            Text(
                "Plays: " + listOf("FLAC", "ALAC", "WAV (PCM/float, up to 32-bit)", "AIFF / AIFF-C", "MP3", "AAC / M4A", "Ogg Vorbis", "Opus", "Matroska audio", "AC-3 / E-AC-3", "AMR").joinToString(", ") + ".",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Text(
                "Not yet supported (skipped when scanning): " + AudioFormats.UNSUPPORTED_EXTENSIONS.sorted().joinToString(", ") { ".$it" } + ".",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
}

@Composable
private fun ToggleRow(title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(body) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
    )
}
