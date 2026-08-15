package dev.hrutvik.devtile.proxy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Brings the watcher back after a reboot or an app update.
 *
 * Both are among the few places a foreground service may still be started from
 * the background, so this is allowed where an arbitrary broadcast would not be.
 * The WRITE_SECURE_SETTINGS grant survives both, so the automation genuinely can
 * pick up where it left off.
 *
 * MY_PACKAGE_REPLACED matters more than it sounds: installing a new build kills
 * the process, and without this the switch still reads "on" while nothing is
 * actually watching — silently broken until the app is next opened.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> ProxyWatcherService.ensureRunning(context)
        }
    }
}
