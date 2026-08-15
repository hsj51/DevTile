package dev.hrutvik.devtile.proxy

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build

/**
 * Who is this network?
 *
 * The obvious answer is the SSID, but it's the least available one. Since
 * Android 10 the SSID needs ACCESS_FINE_LOCATION *and* ACCESS_COARSE_LOCATION
 * (the platform treats fine-without-coarse as ungranted since Android 12) *and*
 * location services on — and even then the app op is granted only `foreground`,
 * so a background job gets nothing regardless of what the user agreed to.
 *
 * Alternatives were measured on Android 17 and none work: NEARBY_WIFI_DEVICES
 * (granted, with location services off) still returns a redacted SSID, since it
 * covers scanning and peer-to-peer rather than the connected AP; /proc/net/arp is
 * SELinux-denied, so the gateway's MAC is unavailable; and DNS/DHCP/domain from
 * LinkProperties add nothing on a typical router that is all three itself.
 *
 * So the SSID is treated as a nice-to-have label, and the durable identity is
 * the default gateway from [LinkProperties]. That is not location-sensitive, so
 * it works with location denied outright and it keeps working in the background
 * job — which is the only reason the automation can function at all.
 *
 * A gateway is not globally unique (every other router is 192.168.1.1), but it
 * doesn't need to be: it distinguishes the handful of networks one person
 * actually uses, and bindings store the SSID too whenever it was visible, so a
 * match on either wins.
 */
data class NetworkIdentity(
    val isWifi: Boolean,
    /** Null when withheld — see [hidden]. */
    val ssid: String?,
    /** Default route's gateway, e.g. "192.168.1.1". Needs no permission. */
    val gateway: String?,
    val hidden: Hidden?
) {

    enum class Hidden { NEEDS_PERMISSION, NEEDS_LOCATION_ENABLED, BACKGROUND_ONLY }

    /** Something to show the user, best available. */
    val label: String
        get() = ssid
            ?: gateway?.let { "Wi-Fi at $it" }
            ?: if (isWifi) "Wi-Fi (unidentified)" else "Not Wi-Fi"

    /** True when we know enough to bind a proxy to this network. */
    val isIdentified: Boolean get() = isWifi && (ssid != null || gateway != null)

    /**
     * Compact identity of *where we are*, ignoring anything about the proxy.
     * Used to notice that the network has actually changed.
     */
    val key: String get() = "$isWifi|$ssid|$gateway"

    fun explain(): String = when {
        !isWifi -> "Not connected to Wi-Fi"
        ssid != null -> "Wi-Fi: \"$ssid\""
        gateway != null -> when (hidden) {
            Hidden.NEEDS_PERMISSION ->
                "Wi-Fi at $gateway — name hidden (location permission not granted)"

            Hidden.NEEDS_LOCATION_ENABLED ->
                "Wi-Fi at $gateway — name hidden (location services off)"

            else -> "Wi-Fi at $gateway — name unavailable"
        }

        else -> "On Wi-Fi but can't identify it"
    }

    companion object {

        private const val UNKNOWN_SSID = "<unknown ssid>"

        fun hasLocationPermission(context: Context): Boolean {
            // Since Android 12 the platform wants both; fine-only reads as
            // ungranted and the SSID stays hidden.
            val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            return fine && coarse
        }

        fun isLocationEnabled(context: Context): Boolean {
            val lm = context.getSystemService(LocationManager::class.java) ?: return false
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lm.isLocationEnabled
            } else {
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ||
                    lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
            }
        }

        /**
         * @param network the network to inspect; defaults to the active one. The
         * job that reacts to connectivity changes passes the network it woke for.
         */
        fun current(context: Context, network: Network? = null): NetworkIdentity {
            val cm = context.getSystemService(ConnectivityManager::class.java)
                ?: return NetworkIdentity(false, null, null, null)
            val target = network ?: cm.activeNetwork
                ?: return NetworkIdentity(false, null, null, null)
            return of(context, cm.getNetworkCapabilities(target), cm.getLinkProperties(target))
        }

        /**
         * Builds an identity from capabilities you already hold.
         *
         * Prefer this with the values handed to a NetworkCallback. Those are
         * both fresher and less redacted than anything
         * `getNetworkCapabilities()` returns: the callback's WifiInfo carries the
         * real SSID when the app holds location permission, whereas the polled
         * one is redacted to "<unknown ssid>". Polling right after a Wi-Fi switch
         * also tends to read the network you just left.
         */
        fun of(
            context: Context,
            caps: NetworkCapabilities?,
            linkProperties: LinkProperties?
        ): NetworkIdentity {
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return NetworkIdentity(false, null, null, null)
            }

            val gateway = defaultGateway(linkProperties)
            val ssid = readSsid(context, caps)
            val hidden = when {
                ssid != null -> null
                !hasLocationPermission(context) -> Hidden.NEEDS_PERMISSION
                !isLocationEnabled(context) -> Hidden.NEEDS_LOCATION_ENABLED
                // Permission and services are both fine, so the likely cause is
                // the foreground-only app op and we're not in the foreground.
                else -> Hidden.BACKGROUND_ONLY
            }
            return NetworkIdentity(true, ssid, gateway, hidden)
        }

        private fun defaultGateway(lp: LinkProperties?): String? =
            lp?.routes
                ?.firstOrNull { route ->
                    route.isDefaultRoute && route.gateway?.isAnyLocalAddress == false
                }
                ?.gateway
                ?.hostAddress

        /**
         * Null when the SSID is withheld or unavailable.
         *
         * Each source is cleaned independently and only then fallen back on.
         * getNetworkCapabilities() hands back a *redacted* WifiInfo — the literal
         * string "<unknown ssid>" rather than null — so chaining on nullity alone
         * would stop at a placeholder and never try WifiManager at all.
         */
        private fun readSsid(context: Context, caps: NetworkCapabilities): String? {
            val fromCaps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                clean((caps.transportInfo as? android.net.wifi.WifiInfo)?.ssid)
            } else {
                null
            }
            return fromCaps ?: clean(legacySsid(context))
        }

        private fun clean(raw: String?): String? {
            val cleaned = raw?.trim()?.removeSurrounding("\"").orEmpty()
            return cleaned.takeIf {
                it.isNotEmpty() && it != UNKNOWN_SSID && it != "0x" && it != "<none>"
            }
        }

        @Suppress("DEPRECATION")
        private fun legacySsid(context: Context): String? =
            context.applicationContext
                .getSystemService(WifiManager::class.java)
                ?.connectionInfo
                ?.ssid
    }
}
