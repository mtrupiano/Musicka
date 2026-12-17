package com.mtrupiano.musicka

import android.app.Application
import com.mtrupiano.musicka.data.LibraryRepository
import com.mtrupiano.musicka.data.LocalNetworkPermission
import com.mtrupiano.musicka.data.NetworkIdentity
import com.mtrupiano.musicka.data.PlaylistRepository
import com.mtrupiano.musicka.data.SettingsRepository
import com.mtrupiano.musicka.data.SourceRepository
import com.mtrupiano.musicka.data.db.MusickaDatabase
import com.mtrupiano.musicka.data.scan.ArtworkStore
import com.mtrupiano.musicka.data.scan.BackgroundScans
import com.mtrupiano.musicka.data.scan.LibraryScanner
import com.mtrupiano.musicka.data.smb.SmbConnectionManager
import com.mtrupiano.musicka.playback.AudioPipeline
import com.mtrupiano.musicka.playback.PlaybackConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency graph; one instance per process, owned by [MusickaApp]. */
class AppContainer(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val database = MusickaDatabase.create(app)
    val settings = SettingsRepository(app)
    val audioPipeline = AudioPipeline()

    // SmbConnectionManager needs credentials from SourceRepository, which needs the manager to
    // invalidate connections; break the cycle with a lazy lookup.
    val network = NetworkIdentity(app)
    val smb: SmbConnectionManager = SmbConnectionManager(
        credentialsFor = { location -> sources.credentialsBlocking(location) },
        networkGuard = { location, creds -> network.check(creds.trustedNetworks, location.host) },
        localNetworkAllowed = { LocalNetworkPermission.granted(app) },
        pinServerIdentity = { location, identity -> sources.pinServerIdentityBlocking(location, identity) },
        persistAuthRejected = { location, rejected -> sources.setAuthRejectedBlocking(location, rejected) },
    )
    val sources = SourceRepository(app, database, smb, network)
    val library = LibraryRepository(database)
    val playlists = PlaylistRepository(database)
    val artwork = ArtworkStore(app)
    val scanner = LibraryScanner(app, database, smb, artwork, appScope)
    val backgroundScans = BackgroundScans(app)
    val playback = PlaybackConnection(app)
}
