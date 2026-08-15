package dev.hrutvik.devtile

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.database.ContentObserver
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import dev.hrutvik.devtile.proxy.ProxyActivity
import dev.hrutvik.devtile.proxy.ProxySettings
import dev.hrutvik.devtile.proxy.ProxyStore
import dev.hrutvik.devtile.proxy.ProxyTileService

/**
 * The switchboard: the flags, the proxy summary, and the tiles you can add.
 *
 * The switches exist because a QS tile tap has to bind this app's process first,
 * which can take seconds from cold. Once this screen is open the process is
 * already warm, so flipping from here is immediate.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var header: LinearLayout
    private lateinit var headerHost: LinearLayout
    private lateinit var grantPanel: LinearLayout
    private lateinit var switchesEyebrow: LinearLayout
    private lateinit var switchesEyebrowHost: LinearLayout
    private lateinit var devSwitch: SwitchCompat
    private lateinit var adbSwitch: SwitchCompat
    private lateinit var wirelessSwitch: SwitchCompat
    private lateinit var wirelessLabel: TextView
    private lateinit var proxyDot: View
    private lateinit var proxyValue: TextView

    private val main = Handler(Looper.getMainLooper())
    private val syncRunnable = Runnable { sync() }

    private val flagObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            // Coalesce: flipping two keys together fires twice.
            main.removeCallbacks(syncRunnable)
            main.postDelayed(syncRunnable, 150)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (routeTilePreferences()) return

        // Edge-to-edge on every API level, so insets behave the same on API 24 as
        // on 35+ where the platform forces it anyway.
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Space.EDGE), dp(Space.GAP), dp(Space.EDGE), dp(Space.SECTION * 2))
        }

        headerHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(headerHost)

        // Only present while the permission is missing. Nothing about it is worth
        // screen space once granted, and the switches already report the flags.
        grantPanel = panelBox().apply {
            // The dot pairs with the title line only, centred on it. Sitting it
            // beside the whole two-line column left it floating above the text.
            addView(
                LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(0, dp(Space.ROW), 0, 0)
                    addView(statusDot(attention()))
                    addView(title("Permission needed"))
                }
            )
            addView(
                body(
                    "DevTile can't change anything until WRITE_SECURE_SETTINGS is " +
                        "granted from a shell."
                ),
                // Indent past the dot so the prose hangs under the title.
                rowParams(topMargin = dp(2)).apply { marginStart = dp(16) }
            )
            addView(
                primaryButton("Show me how") {
                    startActivity(Intent(this@MainActivity, SetupActivity::class.java))
                },
                rowParams(topMargin = dp(Space.TIGHT)).apply {
                    bottomMargin = dp(Space.ROW)
                }
            )
        }
        content.addView(grantPanel, rowParams(topMargin = dp(Space.GAP)))

        // ---- switches --------------------------------------------------------
        switchesEyebrowHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(switchesEyebrowHost, rowParams(topMargin = dp(Space.SECTION)))

        val switches = panelBox()

        val (devRow, dev) = switchRow("Developer options") { on ->
            flip(SecureSettings.DEV_OPTIONS_ONLY, on)
        }
        devSwitch = dev
        switches.addView(devRow)
        switches.addView(rowDivider())

        val (adbRow, adb) = switchRow("USB debugging") { on ->
            // The warning moved from a permanent subtitle to the moment it
            // matters: it's only news when you're switching the thing off.
            if (!on) toast("Any live adb session drops now")
            flip(if (on) SecureSettings.ADB_WITH_DEV_OPTIONS else SecureSettings.ADB_ONLY, on)
        }
        adbSwitch = adb
        switches.addView(adbRow)
        switches.addView(rowDivider())

        val (wirelessRow, wireless) = switchRow("Wireless debugging") { on ->
            flip(
                if (on) SecureSettings.ADB_WIFI_WITH_DEV_OPTIONS
                else SecureSettings.ADB_WIFI_ONLY,
                on
            )
        }
        wirelessSwitch = wireless
        wirelessLabel = (wirelessRow.getChildAt(0) as LinearLayout).getChildAt(0) as TextView
        switches.addView(wirelessRow)

        content.addView(switches, rowParams())

        // ---- proxy -----------------------------------------------------------
        content.addView(eyebrow("Proxy"), rowParams(topMargin = dp(Space.SECTION)))

        val proxyPanel = panelBox()
        proxyDot = statusDot(textDim())
        proxyValue = value("")
        proxyPanel.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(Space.ROW), 0, dp(Space.ROW))
                addView(proxyDot)
                addView(proxyValue)
            }
        )
        proxyPanel.addView(
            ghostButton("Manage proxy") {
                startActivity(Intent(this@MainActivity, ProxyActivity::class.java))
            },
            rowParams().apply { bottomMargin = dp(Space.ROW) }
        )
        content.addView(proxyPanel, rowParams())

        // ---- tiles -----------------------------------------------------------
        content.addView(
            eyebrow("Quick Settings", if (canAddTiles()) "5 tiles" else null),
            rowParams(topMargin = dp(Space.SECTION))
        )

        val tiles = panelBox()
        if (canAddTiles()) {
            val entries = listOf(
                Triple("Dev mode", DevModeTileService::class.java, R.drawable.ic_dev_options),
                Triple(
                    "Developer options",
                    DevOptionsTileService::class.java,
                    R.drawable.ic_developer_options
                ),
                Triple("USB debugging", UsbDebuggingTileService::class.java, R.drawable.ic_usb_debugging),
                Triple(
                    "Wireless debugging",
                    WirelessDebuggingTileService::class.java,
                    R.drawable.ic_wireless_debugging
                ),
                Triple("Proxy", ProxyTileService::class.java, R.drawable.ic_proxy)
            )
            entries.forEachIndexed { index, (label, service, icon) ->
                if (index > 0) tiles.addView(rowDivider())
                tiles.addView(tileRow(label, service, icon))
            }
        } else {
            tiles.addView(
                body("Add the tiles by editing your Quick Settings panel.").apply {
                    setPadding(0, dp(Space.ROW), 0, dp(Space.ROW))
                }
            )
        }
        content.addView(tiles, rowParams())

        val root = ScrollView(this).apply {
            isFillViewport = true
            addView(
                content,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        sync()
    }

    /**
     * Watch the flags while this screen is visible, so a change made from a QS
     * tile, from Settings or over adb shows up here immediately instead of
     * looking stale until the screen is revisited.
     */
    override fun onStart() {
        super.onStart()
        val uris = SecureSettings.observedUris() + ProxySettings.observedUris()
        uris.forEach { contentResolver.registerContentObserver(it, false, flagObserver) }
    }

    override fun onStop() {
        contentResolver.unregisterContentObserver(flagObserver)
        main.removeCallbacks(syncRunnable)
        super.onStop()
    }

    private fun canAddTiles() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** Pull every control back in line with what the settings provider says. */
    private fun sync() {
        val granted = SecureSettings.canWrite(this)
        val dev = isSet(SecureSettings.DEV_OPTIONS)
        val adb = isSet(SecureSettings.ADB)
        val wirelessSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val wireless = wirelessSupported && isSet(SecureSettings.ADB_WIFI)

        // The wordmark reports health: amber glyph when something needs doing.
        headerHost.removeAllViews()
        header = brandHeader("Developer flags and proxy, one tap away", !granted)
        headerHost.addView(header)

        grantPanel.visibility = if (granted) View.GONE else View.VISIBLE

        val on = listOf(dev, adb, wireless).count { it }
        val total = if (wirelessSupported) 3 else 2
        switchesEyebrowHost.removeAllViews()
        switchesEyebrow = eyebrow("Switches", "$on/$total on")
        switchesEyebrowHost.addView(switchesEyebrow)

        devSwitch.isChecked = dev
        adbSwitch.isChecked = adb
        wirelessSwitch.isChecked = wireless
        wirelessSwitch.isEnabled = granted && wirelessSupported
        wirelessLabel.text =
            if (wirelessSupported) "Wireless debugging"
            else "Wireless debugging · needs Android 11"
        devSwitch.isEnabled = granted
        adbSwitch.isEnabled = granted

        val proxy = ProxySettings.current(contentResolver)
        val featureOn = ProxyStore(this).featureEnabled
        proxyValue.text = when {
            !featureOn -> "off"
            proxy != null -> proxy.toString()
            else -> "not connected"
        }
        proxyValue.setTextColor(if (featureOn && proxy != null) live() else textDim())
        proxyDot.background = (proxyDot.background as android.graphics.drawable.GradientDrawable)
            .apply { setColor(if (featureOn && proxy != null) live() else textDim()) }
    }

    private fun flip(keys: List<String>, on: Boolean) {
        if (!SecureSettings.canWrite(this)) {
            toast("Not granted yet — see \"Permission needed\" above")
        } else if (!SecureSettings.write(contentResolver, keys, on)) {
            toast("The system refused the write")
        }
        sync()
    }

    private fun isSet(key: String) = SecureSettings.isSet(contentResolver, key)

    private fun toast(text: String) =
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    /**
     * Handles a long-press on a QS tile.
     *
     * SystemUI sends ACTION_QS_TILE_PREFERENCES with the tile's component in
     * [Intent.EXTRA_COMPONENT_NAME]. One activity serves the whole package, so
     * this routes: the Proxy tile opens the proxy manager, everything else stays
     * here. Returns true when it has forwarded and this instance should stop.
     */
    private fun routeTilePreferences(): Boolean {
        if (intent?.action != "android.service.quicksettings.action.QS_TILE_PREFERENCES") {
            return false
        }

        val tile = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<ComponentName>(Intent.EXTRA_COMPONENT_NAME)
        }

        if (tile?.className == ProxyTileService::class.java.name) {
            startActivity(Intent(this, ProxyActivity::class.java))
            finish()
            return true
        }
        return false
    }

    /** A tile the user can add, as a row rather than a wall of buttons. */
    private fun tileRow(label: String, service: Class<*>, iconRes: Int): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(0, dp(Space.ROW), 0, dp(Space.ROW))
            isClickable = true

            addView(
                android.widget.ImageView(this@MainActivity).apply {
                    setImageResource(iconRes)
                    androidx.core.widget.ImageViewCompat.setImageTintList(
                        this,
                        android.content.res.ColorStateList.valueOf(textDim())
                    )
                },
                LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                    marginEnd = dp(Space.ROW)
                }
            )
            addView(
                title(label).apply { textSize = 15f },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            // A plus rather than the word "add" five times down the panel.
            addView(
                title("+").apply {
                    textSize = 20f
                    setTextColor(accent())
                }
            )

            setOnClickListener {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@setOnClickListener
                getSystemService(StatusBarManager::class.java).requestAddTileService(
                    ComponentName(this@MainActivity, service),
                    label,
                    Icon.createWithResource(this@MainActivity, iconRes),
                    mainExecutor
                ) { result ->
                    Toast.makeText(
                        this@MainActivity,
                        if (result == 2) "$label added" else "$label: $result",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
}
