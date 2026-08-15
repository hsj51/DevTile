package dev.hrutvik.devtile.proxy

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.hrutvik.devtile.SecureSettings

/**
 * The Proxy switch, in Quick Settings.
 *
 * This is deliberately the *same* control as the "Proxy" switch on the proxy
 * screen, not a second concept beside it. It used to be a connect/disconnect
 * button that went unavailable whenever the feature switch was off, which left
 * a dead tile in the panel and no way to explain what it was for.
 *
 * On means DevTile manages the device proxy: it connects whatever is saved for
 * this network now, and keeps doing so as the Wi-Fi changes. Off hands back any
 * proxy DevTile applied and stops touching the setting.
 *
 * Long-press opens the proxy screen, where the same switch lives.
 */
class ProxyTileService : TileService() {

    private val main = Handler(Looper.getMainLooper())

    override fun onTileAdded() = refresh()

    override fun onStartListening() {
        // Pulling down Quick Settings binds this service, which is a far more
        // frequent opportunity to notice a dead watcher than opening the app.
        ProxyWatcherService.ensureRunning(this)
        refresh()
    }

    override fun onClick() {
        if (!SecureSettings.canWrite(this)) {
            openManager()
            return
        }

        val turningOn = !ProxyStore(this).featureEnabled

        // Switching on evaluates, which probes a socket — off the main thread.
        render(subtitle = if (turningOn) "Connecting…" else "…", state = Tile.STATE_UNAVAILABLE)
        val context = applicationContext
        Thread {
            ProxyFeature.setEnabled(context, turningOn)
            main.post { refresh() }
        }.start()
    }

    private fun refresh() {
        val granted = SecureSettings.canWrite(this)
        val enabled = ProxyStore(this).featureEnabled
        val proxy = if (granted) ProxySettings.current(contentResolver) else null

        render(
            subtitle = when {
                !granted -> "Grant via adb"
                !enabled -> "Off"
                proxy != null -> proxy.toString()
                // On, but nothing saved matches where we are.
                else -> "On · nothing to connect"
            },
            state = when {
                !granted -> Tile.STATE_UNAVAILABLE
                enabled -> Tile.STATE_ACTIVE
                else -> Tile.STATE_INACTIVE
            }
        )
    }

    private fun render(subtitle: String, state: Int) {
        val tile = qsTile ?: return
        tile.label = "Proxy"
        tile.state = state
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.updateTile()
    }

    private fun openManager() {
        val intent = Intent(this, ProxyActivity::class.java)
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
}
