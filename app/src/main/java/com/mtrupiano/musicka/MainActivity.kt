package com.mtrupiano.musicka

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import com.mtrupiano.musicka.data.LocalNetworkPermission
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

    private fun requestPermissionsOrScan() = lifecycleScope.launch {
        // Existing network shares can't be played on Android 17+ without local network access.
        val hasShares = container.database.sourceDao().getSmbSources().isNotEmpty()
        val needed = buildList {
            add(Manifest.permission.READ_MEDIA_AUDIO)
            add(Manifest.permission.POST_NOTIFICATIONS)
            if (hasShares) addAll(LocalNetworkPermission.toRequest)
        }.filter { ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) permissions.launch(needed.toTypedArray())
        if (Manifest.permission.READ_MEDIA_AUDIO !in needed) onAudioPermissionGranted()
    }

    /**
     * Adds the device library on first run, then does a quick incremental scan of local sources, and
     * queues a background scan of shares not scanned in the last hour (skipped if not on a trusted network).
     */
    private fun onAudioPermissionGranted() {
        lifecycleScope.launch {
            container.sources.ensureMediaStoreSource()
            container.scanner.scanAll(includeNetwork = false)
            container.backgroundScans.scanStaleShares(container.settings.scan.value, container.database.sourceDao().getAll())
        }
    }
}
