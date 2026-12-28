package io.github.ctrl0477.habi.reminders

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import io.github.ctrl0477.habi.habi

/** The phone settings that decide whether reminders can work. */
data class PhoneStatus(
    val notifications: Boolean,
    val preciseLocation: Boolean,
    val backgroundLocation: Boolean,
    val locationOn: Boolean,
    val networkLocationOn: Boolean,
) {
    companion object {
        fun read(context: Context): PhoneStatus {
            val location = context.getSystemService(LocationManager::class.java)
            fun granted(permission: String) =
                context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
            return PhoneStatus(
                notifications = context.habi.notifier.canRemind(),
                preciseLocation = granted(Manifest.permission.ACCESS_FINE_LOCATION),
                backgroundLocation = granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                locationOn = location.isLocationEnabled,
                networkLocationOn = location.isProviderEnabled(LocationManager.NETWORK_PROVIDER),
            )
        }
    }
}
