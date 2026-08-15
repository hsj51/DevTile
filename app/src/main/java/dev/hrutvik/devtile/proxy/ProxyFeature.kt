package dev.hrutvik.devtile.proxy

import android.content.Context

/**
 * Turning the whole proxy feature on and off.
 *
 * Lives here rather than in the activity because the QS tile is the same
 * control: a tile that did something subtly different from the switch it mirrors
 * would be worse than no tile at all.
 *
 * Blocking — switching on runs an evaluation, which probes. Never call from the
 * main thread.
 */
object ProxyFeature {

    /** Returns a line describing what happened, for "Activity". */
    fun setEnabled(context: Context, on: Boolean): String {
        val store = ProxyStore(context)
        store.featureEnabled = on

        if (on) {
            ProxyWatcherService.ensureRunning(context)
            // Connect straight away if this network has something saved, rather
            // than waiting for the next Wi-Fi change.
            return ProxyAutomation.evaluate(context).summary
        }

        ProxyWatcherService.stop(context)

        // Hand back only what we applied; a proxy set elsewhere is not ours to
        // clear just because this feature was switched off.
        val existing = ProxySettings.current(context.contentResolver)
        val summary = when {
            existing == null -> "Proxy off"
            existing.toString() != store.appliedByUs ->
                "Proxy off — left $existing alone, it wasn't set by DevTile"

            ProxySettings.clear(context.contentResolver) -> {
                store.appliedByUs = ""
                "Proxy off — disconnected $existing"
            }

            else -> "Proxy off — couldn't disconnect $existing"
        }
        store.lastAction = summary
        return summary
    }
}
