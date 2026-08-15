package dev.hrutvik.devtile.proxy

import android.content.ContentResolver
import android.content.Context
import android.net.ConnectivityManager
import android.provider.Settings
import android.util.Log
import dev.hrutvik.devtile.SecureSettings

/**
 * Reads and writes the device-wide HTTP proxy.
 *
 * Three keys have to move together, the same trio the upstream proxy-toggle app
 * writes: the legacy combined `http_proxy`, plus the split
 * `global_http_proxy_host` / `global_http_proxy_port` that ConnectivityService
 * actually reads. Writing only one of them leaves the device in a state where
 * the Settings UI and the network stack disagree.
 *
 * The split keys are @hide in the SDK, hence the string literals.
 */
object ProxySettings {

    private const val KEY_HOST = "global_http_proxy_host"
    private const val KEY_PORT = "global_http_proxy_port"
    private const val KEY_EXCLUSIONS = "global_http_proxy_exclusion_list"

    /** What a cleared proxy looks like on a stock device. */
    private const val CLEARED_HOST = ""
    private const val CLEARED_PORT = "0"
    private const val CLEARED_HTTP_PROXY = ":0"

    /**
     * The settings URIs to watch to notice a proxy change made anywhere else —
     * Settings, adb, another app, or our own background job. Kept here so the
     * key strings stay in one place.
     */
    fun observedUris(): List<android.net.Uri> = listOf(
        Settings.Global.getUriFor(KEY_HOST),
        Settings.Global.getUriFor(KEY_PORT),
        Settings.Global.getUriFor(KEY_EXCLUSIONS),
        Settings.Global.getUriFor(Settings.Global.HTTP_PROXY)
    )

    /** The proxy currently stored in Settings.Global, or null if none is set. */
    fun current(cr: ContentResolver): ProxyAddress? {
        val host = Settings.Global.getString(cr, KEY_HOST).orEmpty()
        val port = Settings.Global.getString(cr, KEY_PORT)?.toIntOrNull() ?: 0
        return if (host.isEmpty() || port == 0) null else ProxyAddress(host, port)
    }

    fun exclusions(cr: ContentResolver): String =
        Settings.Global.getString(cr, KEY_EXCLUSIONS).orEmpty()

    /**
     * What the network stack *actually* resolved the proxy to, which is not
     * always what we wrote — the framework re-parses the stored strings and
     * silently ignores anything it dislikes. Used to prove a hostname proxy is
     * genuinely in effect rather than merely stored.
     */
    fun effective(context: Context): String {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val info = cm?.defaultProxy ?: return "none"
        val host = info.host ?: return "none"
        return "$host:${info.port}"
    }

    /** Returns false if the write was refused, i.e. the permission is gone. */
    fun apply(cr: ContentResolver, address: ProxyAddress, exclusions: String = ""): Boolean =
        write(cr, address.host, address.port.toString(), "$address", exclusions)

    /** Returns false if the write was refused. */
    fun clear(cr: ContentResolver): Boolean =
        write(cr, CLEARED_HOST, CLEARED_PORT, CLEARED_HTTP_PROXY, "")

    private fun write(
        cr: ContentResolver,
        host: String,
        port: String,
        httpProxy: String,
        exclusions: String
    ): Boolean = try {
        Settings.Global.putString(cr, KEY_HOST, host)
        Settings.Global.putString(cr, KEY_PORT, port)
        Settings.Global.putString(cr, KEY_EXCLUSIONS, exclusions)
        Settings.Global.putString(cr, Settings.Global.HTTP_PROXY, httpProxy)
        true
    } catch (e: SecurityException) {
        Log.w(SecureSettings.TAG, "Proxy write refused; WRITE_SECURE_SETTINGS missing", e)
        false
    }
}
