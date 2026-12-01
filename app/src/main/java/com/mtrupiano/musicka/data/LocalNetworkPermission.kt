package com.mtrupiano.musicka.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager

/**
 * Android 17 blocks connections to devices on the local network (such as a NAS) unless the app holds
 * [Manifest.permission.ACCESS_LOCAL_NETWORK], shown to the user as part of "Nearby devices".
 */
object LocalNetworkPermission {
    const val PERMISSION = Manifest.permission.ACCESS_LOCAL_NETWORK

    fun granted(context: Context): Boolean =
        context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
}
