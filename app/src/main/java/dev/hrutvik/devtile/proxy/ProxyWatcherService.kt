package dev.hrutvik.devtile.proxy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import dev.hrutvik.devtile.R
import dev.hrutvik.devtile.SecureSettings
import java.util.concurrent.Executors

/**
 * Applies the bound proxy the moment the network changes.
 *
 * This is a foreground service because nothing cheaper actually works.
 * JobScheduler was tried first and measurably cannot do it: a self-re-arming
 * 30s job gets batched into a ~12 hour window even in standby bucket ACTIVE,
 * and the periodic APIs floor at 15 minutes. The only prompt, both-directions
 * signal is [ConnectivityManager.registerDefaultNetworkCallback], and that needs
 * a process that stays alive.
 *
 * It is close to free in power terms despite the notification: no wakelock, no
 * timer, no polling. The callback is push-based, so between network changes this
 * costs RAM residency and no CPU at all — strictly less than the ~90s alarm poll
 * it replaced, which woke the CPU out of idle around a thousand times a day.
 *
 * Runs only while auto-apply is on; switching that off stops the service and
 * takes the notification with it.
 */
class ProxyWatcherService : Service() {

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var registered = false
    private var latestSummary = "Watching for network changes"

    /** State of the world last time we reached the state the bindings asked for. */
    private var settledSignature: String? = null
    private var lastNetworkKey: String? = null
    private var retryCount = 0

    private val evaluateRunnable = Runnable { evaluate() }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = schedule()
        override fun onLost(network: Network) = schedule()

        override fun onCapabilitiesChanged(
            network: Network,
            caps: NetworkCapabilities
        ) = schedule()

        override fun onLinkPropertiesChanged(
            network: Network,
            props: LinkProperties
        ) = schedule()
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()

        val store = ProxyStore(this)
        if (!store.featureEnabled || !store.autoApplyEnabled) {
            // Switched off while we were down; don't linger.
            stopSelf()
            return START_NOT_STICKY
        }

        if (!registered) {
            getSystemService(ConnectivityManager::class.java)
                ?.registerDefaultNetworkCallback(callback)
            registered = true
            // Settle whatever changed while we weren't running.
            schedule()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (registered) {
            runCatching {
                getSystemService(ConnectivityManager::class.java)
                    ?.unregisterNetworkCallback(callback)
            }
            registered = false
        }
        main.removeCallbacks(evaluateRunnable)
        io.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Coalesces the burst of callbacks a single network change produces. */
    private fun schedule() {
        main.removeCallbacks(evaluateRunnable)
        main.postDelayed(evaluateRunnable, DEBOUNCE_MS)
    }

    private fun evaluate() {
        io.execute {
            val netKey = networkKey()
            if (netKey != lastNetworkKey) {
                lastNetworkKey = netKey
                retryCount = 0
            }

            // onCapabilitiesChanged also fires for things we don't care about,
            // signal strength among them, so a moving phone would otherwise wake
            // this service constantly to re-decide an unchanged situation.
            val signature = "$netKey|${ProxySettings.current(contentResolver)}"
            if (signature == settledSignature) return@execute

            val outcome = try {
                ProxyAutomation.evaluate(applicationContext)
            } catch (e: Exception) {
                Log.w(SecureSettings.TAG, "proxy watcher service failed", e)
                null
            } ?: return@execute

            latestSummary = outcome.summary

            when {
                outcome.settled -> {
                    settledSignature = "${networkKey()}|${ProxySettings.current(contentResolver)}"
                    retryCount = 0
                }

                retryCount < RETRY_DELAYS_MS.size -> {
                    // Most often this is a proxy that simply isn't up yet — you
                    // joined the network before starting Charles. Give it a few
                    // bounded chances rather than waiting for the next network
                    // event, which might not come for hours.
                    val delay = RETRY_DELAYS_MS[retryCount]
                    retryCount++
                    Log.i(SecureSettings.TAG, "proxy watcher retrying in ${delay}ms")
                    main.postDelayed(evaluateRunnable, delay)
                }

                else -> {
                    // Out of retries; wait for the situation to actually change.
                    settledSignature = signature
                }
            }

            main.post { startForegroundCompat() }
        }
    }

    /** Identity of the network only, ignoring the proxy currently set. */
    private fun networkKey(): String {
        val identity = NetworkIdentity.current(applicationContext)
        return "${identity.isWifi}|${identity.ssid}|${identity.gateway}"
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    /**
     * Carries the current state rather than boilerplate, so the notification the
     * user is paying for at least tells them something.
     */
    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, ProxyActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val proxy = ProxySettings.current(contentResolver)
        val title = proxy?.let { "Proxy: $it" } ?: "Proxy: not set"

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle(title)
            .setContentText(latestSummary)
            .setStyle(Notification.BigTextStyle().bigText(latestSummary))
            .setSmallIcon(R.drawable.ic_proxy)
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Proxy watcher",
            // MIN keeps it silent and collapsed at the bottom of the shade.
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Shown while DevTile is applying proxies on network changes"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    companion object {

        private const val CHANNEL_ID = "proxy_watcher"
        private const val NOTIFICATION_ID = 4712
        private const val DEBOUNCE_MS = 400L

        /** Bounded backoff for a proxy that isn't answering yet. */
        private val RETRY_DELAYS_MS = longArrayOf(5_000L, 15_000L, 45_000L)

        fun start(context: Context) {
            val intent = Intent(context, ProxyWatcherService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ProxyWatcherService::class.java))
        }

        /** Starts the watcher if it should be running. Cheap to call repeatedly. */
        fun ensureRunning(context: Context) {
            val store = ProxyStore(context)
            if (store.featureEnabled && store.autoApplyEnabled) start(context)
        }
    }
}
