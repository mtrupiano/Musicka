package com.mtrupiano.musicka.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Android 17 blocks connections to devices on the local network (such as a NAS) unless the app holds
 * [Manifest.permission.ACCESS_LOCAL_NETWORK], shown to the user as part of "Nearby devices". Earlier
 * versions don't have the permission at all (it can never be granted there), so it counts as granted.
 */
object LocalNetworkPermission {
    // Inlined at compile time, and only requested or checked when [required].
    @SuppressLint("InlinedApi")
    const val PERMISSION = Manifest.permission.ACCESS_LOCAL_NETWORK

    /** First API level that enforces [PERMISSION] (Android 17). */
    private const val ENFORCED_FROM = 37

    /** Whether this device enforces the permission, i.e. whether it's worth requesting. */
    val required: Boolean get() = Build.VERSION.SDK_INT >= ENFORCED_FROM

    /** [PERMISSION] if this device enforces it, otherwise nothing; for building permission requests. */
    val toRequest: Array<String> get() = if (required) arrayOf(PERMISSION) else emptyArray()

    fun granted(context: Context): Boolean =
        !required || context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
}
