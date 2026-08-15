package dev.hrutvik.devtile

import android.app.PendingIntent
import android.content.Intent
import android.database.ContentObserver
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Base class for a QS tile that flips one or more Settings.Global flags.
 *
 * Requires android.permission.WRITE_SECURE_SETTINGS, which is signature|privileged.
 * A normal (non-system) build can only get it via:
 *   adb shell pm grant dev.hrutvik.devtile android.permission.WRITE_SECURE_SETTINGS
 * or with root:
 *   su -c pm grant dev.hrutvik.devtile android.permission.WRITE_SECURE_SETTINGS
 *
 * The grant survives reboots and app restarts (not reinstalls), so the tile can
 * turn ADB back on after you've turned it off — which is the whole point.
 *
 * On click latency: most of the delay you feel on the first tap is SystemUI
 * binding this service, which cold-starts the app process — measured at ~3s on
 * a Pixel, and entirely outside this class's control. What we can control is
 * everything after onClick arrives, so the tile repaints before it touches the
 * settings provider rather than after. See README.
 */
abstract class SecureSettingTileService : TileService() {

    /** Keys written when switching this tile ON. */
    protected abstract val keys: List<String>

    /**
     * Keys written when switching OFF, defaulting to [keys].
     *
     * The two differ where enabling something implies enabling a prerequisite:
     * USB and wireless debugging both need Developer options on, so they turn it
     * on with them — but turning debugging off is no reason to tear Developer
     * options down again, which would close the Settings screen you were probably
     * heading for.
     */
    protected open val disableKeys: List<String> get() = keys

    /** Label shown under the tile. */
    protected abstract val tileLabel: String

    /**
     * False when the flag doesn't exist on this Android version. The tile then
     * shows as unavailable rather than silently writing a key nothing reads.
     */
    protected open val isSupported: Boolean get() = true

    /** Shown as the subtitle when [isSupported] is false. */
    protected open val unsupportedReason: String get() = "Not supported"

    /**
     * Keeps the tile honest while the panel is open: Developer options can also
     * be flipped from Settings, the in-app switches, or adb.
     */
    private val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean) = refresh()
    }
    private var observing = false

    override fun onTileAdded() = refresh()

    override fun onStartListening() {
        if (!observing) {
            keys.forEach {
                contentResolver.registerContentObserver(
                    Settings.Global.getUriFor(it), false, observer
                )
            }
            observing = true
        }
        refresh()
    }

    override fun onStopListening() {
        if (observing) {
            contentResolver.unregisterContentObserver(observer)
            observing = false
        }
    }

    override fun onClick() {
        if (!isSupported) {
            openDeveloperSettings()
            return
        }
        if (!canWriteSecureSettings()) {
            openDeveloperSettings()
            return
        }

        val next = !isOn()

        // Repaint first. The tap has already paid for a service bind; don't
        // also make the user wait on binder round-trips to the settings
        // provider before the tile visibly moves.
        render(on = next, granted = true)

        val target = if (next) keys else disableKeys
        if (!SecureSettings.write(contentResolver, target, next)) {
            // Refused after all — snap back to the truth and hand off.
            refresh()
            openDeveloperSettings()
        }
    }

    /** Tile is "active" only when every key it owns is set to 1. */
    protected open fun isOn(): Boolean = keys.all { isSet(it) }

    protected fun isSet(key: String): Boolean =
        SecureSettings.isSet(contentResolver, key)

    protected fun canWriteSecureSettings(): Boolean =
        SecureSettings.canWrite(this)

    private fun refresh() {
        val granted = canWriteSecureSettings()
        render(on = granted && isSupported && isOn(), granted = granted)
    }

    private fun render(on: Boolean, granted: Boolean) {
        val tile = qsTile ?: return

        tile.label = tileLabel
        tile.state = when {
            !isSupported || !granted -> Tile.STATE_UNAVAILABLE
            on -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !isSupported -> unsupportedReason
                !granted -> "Grant via adb"
                on -> "On"
                else -> "Off"
            }
        }
        tile.updateTile()
    }

    /** Fallback when we can't write the setting: just open the settings screen. */
    private fun openDeveloperSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        const val TAG = SecureSettings.TAG
        val DEV_OPTIONS = SecureSettings.DEV_OPTIONS
        val ADB = SecureSettings.ADB
    }
}
