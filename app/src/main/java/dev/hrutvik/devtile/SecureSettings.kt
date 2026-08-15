package dev.hrutvik.devtile

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

/**
 * The two Settings.Global flags this app owns, plus the permission check that
 * gates writing them.
 *
 * Shared by the QS tiles and the in-app switches so both paths agree on what
 * "on" means and write the same key groups.
 */
object SecureSettings {

    const val TAG = "DevTile"

    val DEV_OPTIONS: String = Settings.Global.DEVELOPMENT_SETTINGS_ENABLED
    val ADB: String = Settings.Global.ADB_ENABLED

    /**
     * Wireless debugging, i.e. adb over Wi-Fi. Android 11+ only, and @hide in the
     * SDK, hence the literal — this is the key the Settings toggle writes.
     */
    const val ADB_WIFI = "adb_wifi_enabled"

    /** Keys written together, mirroring the tiles. */
    val DEV_OPTIONS_ONLY = listOf(DEV_OPTIONS)
    val ADB_WITH_DEV_OPTIONS = listOf(ADB, DEV_OPTIONS)
    val ADB_WIFI_WITH_DEV_OPTIONS = listOf(ADB_WIFI, DEV_OPTIONS)

    /**
     * Used when switching debugging off: leave Developer options alone. Turning
     * debugging off is no reason to hide the settings screen behind it.
     */
    val ADB_ONLY = listOf(ADB)
    val ADB_WIFI_ONLY = listOf(ADB_WIFI)
    val BOTH = listOf(DEV_OPTIONS, ADB)

    /** Dev mode's full set: developer options plus both debugging transports. */
    val EVERYTHING = listOf(DEV_OPTIONS, ADB, ADB_WIFI)

    /**
     * URIs to watch so the UI notices a flag changed from a QS tile, from
     * Settings, or over adb, instead of going stale until the screen is
     * revisited.
     */
    fun observedUris(): List<android.net.Uri> = listOf(
        Settings.Global.getUriFor(DEV_OPTIONS),
        Settings.Global.getUriFor(ADB),
        Settings.Global.getUriFor(ADB_WIFI)
    )

    fun isSet(cr: ContentResolver, key: String): Boolean =
        Settings.Global.getInt(cr, key, 0) == 1

    /** Returns false if the write was refused, i.e. the permission is gone. */
    fun write(cr: ContentResolver, keys: List<String>, on: Boolean): Boolean = try {
        val value = if (on) 1 else 0
        keys.forEach { Settings.Global.putInt(cr, it, value) }
        true
    } catch (e: SecurityException) {
        Log.w(TAG, "WRITE_SECURE_SETTINGS missing or revoked", e)
        false
    }

    fun canWrite(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    fun grantCommand(packageName: String) =
        "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
}
