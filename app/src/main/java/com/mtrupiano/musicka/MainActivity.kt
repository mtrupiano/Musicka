package com.mtrupiano.musicka

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.mtrupiano.musicka.ui.MusickaRoot
import com.mtrupiano.musicka.ui.theme.MusickaTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val container get() = (application as MusickaApp).container

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.READ_MEDIA_AUDIO] == true) onAudioPermissionGranted()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MusickaTheme {
                MusickaRoot(container)
            }
        }
        if (savedInstanceState == null) requestPermissionsOrScan()
    }

    override fun onStart() {
        super.onStart()
        container.playback.connect()
    }

    override fun onStop() {
        container.playback.disconnect()
        super.onStop()
    }

    private fun requestPermissionsOrScan() {
        val needed = listOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
            .filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) permissions.launch(needed.toTypedArray())
        if (Manifest.permission.READ_MEDIA_AUDIO !in needed) onAudioPermissionGranted()
    }

    /** Adds the device library on first run, then does a quick incremental scan of local sources. */
    private fun onAudioPermissionGranted() {
        lifecycleScope.launch {
            container.sources.ensureMediaStoreSource()
            container.scanner.scanAll(includeNetwork = false)
        }
    }
}
