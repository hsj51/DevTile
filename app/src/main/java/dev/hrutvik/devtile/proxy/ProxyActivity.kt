package dev.hrutvik.devtile.proxy

import android.Manifest
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Color
import android.net.Uri
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.widget.ImageViewCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import dev.hrutvik.devtile.R
import dev.hrutvik.devtile.SecureSettings
import dev.hrutvik.devtile.Space
import dev.hrutvik.devtile.accent
import dev.hrutvik.devtile.backButton
import dev.hrutvik.devtile.body
import dev.hrutvik.devtile.brandHeader
import dev.hrutvik.devtile.danger
import dev.hrutvik.devtile.dp
import dev.hrutvik.devtile.edge
import dev.hrutvik.devtile.eyebrow
import dev.hrutvik.devtile.ghostButton
import dev.hrutvik.devtile.live
import dev.hrutvik.devtile.attention
import dev.hrutvik.devtile.panelBox
import dev.hrutvik.devtile.primaryButton
import dev.hrutvik.devtile.rowDivider
import dev.hrutvik.devtile.rowParams
import dev.hrutvik.devtile.setEnabledVisibly
import dev.hrutvik.devtile.statusDot
import dev.hrutvik.devtile.switchRow
import dev.hrutvik.devtile.textColor
import dev.hrutvik.devtile.textDim
import dev.hrutvik.devtile.title
import dev.hrutvik.devtile.value
import java.util.concurrent.Executors

/**
 * Proxy manager: set a proxy by hand, bind one to the network you're on, and see
 * what the automation last did.
 *
 * Anything touching the network (probing, DNS) runs on [io] and posts back;
 * everything else is a settings-provider read, cheap enough inline.
 */
class ProxyActivity : AppCompatActivity() {

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private lateinit var store: ProxyStore

    private lateinit var headerHost: LinearLayout
    private lateinit var statusEyebrowHost: LinearLayout
    private lateinit var savedEyebrowHost: LinearLayout
    private lateinit var activityEyebrowHost: LinearLayout
    private lateinit var statusDotView: View
    private lateinit var featureSwitch: SwitchCompat
    private lateinit var statusText: TextView
    private lateinit var wifiText: TextView
    private lateinit var locationButton: Button
    private lateinit var input: EditText
    private lateinit var bindButton: Button
    private lateinit var applyButton: Button
    private lateinit var testButton: Button
    private lateinit var clearButton: Button
    private lateinit var autoSwitch: SwitchCompat
    private lateinit var lastActionText: TextView
    private lateinit var bindingList: LinearLayout

    /** Bindings whose address list is open. Purely view state. */
    private val expandedKeys = mutableSetOf<String>()

    /**
     * Both are requested together: since Android 12 the platform treats
     * fine-without-coarse as ungranted and keeps the SSID hidden.
     */
    private val requestLocation =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val blocked = result.values.any { !it } &&
                !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
            when {
                // The prompt was suppressed, so land the user where the setting
                // actually lives rather than making them tap again.
                blocked -> openAppInfo()

                result.values.any { !it } ->
                    toast("Wi-Fi names stay hidden; matching falls back to the gateway")
            }
            sync()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        store = ProxyStore(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Space.EDGE), dp(Space.GAP), dp(Space.EDGE), dp(Space.SECTION * 2))
        }

        content.addView(backButton { finish() })

        headerHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(headerHost)

        // ---- the two switches that govern everything else ---------------------
        content.addView(eyebrow("Automation"), rowParams(topMargin = dp(Space.GAP)))

        val controls = panelBox()
        val (featureRow, feature) = switchRow(
            "Proxy",
            "Off means DevTile never touches the device proxy"
        ) { on -> onFeatureToggled(on) }
        featureSwitch = feature
        controls.addView(featureRow)
        controls.addView(rowDivider())

        val (autoRow, auto) = switchRow(
            "Auto-connect",
            "Connects and disconnects as the Wi-Fi changes"
        ) { on ->
            store.autoApplyEnabled = on
            if (on) {
                ProxyWatcherService.start(this)
                runEvaluate()
            } else {
                ProxyWatcherService.stop(this)
                sync()
            }
        }
        autoSwitch = auto
        controls.addView(autoRow)
        content.addView(controls, rowParams())

        // ---- where we are, and what's connected -------------------------------
        statusEyebrowHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(statusEyebrowHost, rowParams(topMargin = dp(Space.SECTION)))

        val here = panelBox()
        statusDotView = statusDot(textDim())
        statusText = value("")
        here.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(Space.ROW), 0, dp(Space.TIGHT))
                addView(statusDotView)
                addView(statusText)
            }
        )
        wifiText = body("")
        here.addView(wifiText, rowParams().apply { bottomMargin = dp(Space.ROW) })
        locationButton = ghostButton("", attention()) { onLocationButton() }
        here.addView(locationButton, rowParams().apply { bottomMargin = dp(Space.ROW) })
        content.addView(here, rowParams())

        // ---- add a proxy ------------------------------------------------------
        content.addView(eyebrow("Add a proxy"), rowParams(topMargin = dp(Space.SECTION)))

        val entry = panelBox()
        input = EditText(this).apply {
            hint = "192.168.1.200:8888"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            textSize = 15f
            typeface = android.graphics.Typeface.MONOSPACE
            background = null
            setPadding(0, dp(Space.ROW), 0, dp(Space.TIGHT))
            setTextColor(textColor())
        }
        entry.addView(input)
        entry.addView(rowDivider())

        applyButton = ghostButton("Connect") { onApply() }
        testButton = ghostButton("Test") { onTest() }
        clearButton = ghostButton("Disconnect", danger()) { onClear() }
        entry.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(Space.ROW), 0, 0)
                addView(applyButton, buttonInRow())
                addView(testButton, buttonInRow(marginStart = dp(Space.TIGHT)))
                addView(clearButton, buttonInRow(marginStart = dp(Space.TIGHT)))
            }
        )
        bindButton = primaryButton("") { onBind() }
        entry.addView(
            bindButton,
            rowParams(topMargin = dp(Space.ROW)).apply { bottomMargin = dp(Space.ROW) }
        )
        content.addView(entry, rowParams())

        // ---- saved networks ---------------------------------------------------
        savedEyebrowHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(savedEyebrowHost, rowParams(topMargin = dp(Space.SECTION)))

        bindingList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(bindingList, rowParams())

        // ---- activity ---------------------------------------------------------
        // Last, because it's the thing you consult after something happened, not
        // something you act on.
        activityEyebrowHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(activityEyebrowHost, rowParams(topMargin = dp(Space.SECTION)))

        val activityPanel = panelBox()
        lastActionText = value("", textDim()).apply {
            textSize = 12f
            setPadding(0, dp(Space.ROW), 0, dp(Space.ROW))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        activityPanel.addView(lastActionText)
        content.addView(activityPanel, rowParams())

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
     * Watch for changes made anywhere else while this screen is open: the
     * background job, the QS tile, adb, or Settings itself. Registered for the
     * visible lifetime only — there's nothing to redraw when we're stopped.
     */
    override fun onStart() {
        super.onStart()

        // Self-heal: an aggressive OEM battery manager can kill the watcher, and
        // the switch would then read "on" while nothing was running.
        ProxyWatcherService.ensureRunning(this)

        ProxySettings.observedUris().forEach {
            contentResolver.registerContentObserver(it, false, proxyObserver)
        }
        // The "Current network" section goes stale on a Wi-Fi change just as
        // readily as the proxy rows do, so watch connectivity too.
        val cm = getSystemService(ConnectivityManager::class.java)
        if (cm != null) {
            cm.registerDefaultNetworkCallback(networkCallback)
            watching = true
        }
    }

    override fun onStop() {
        contentResolver.unregisterContentObserver(proxyObserver)
        if (watching) {
            getSystemService(ConnectivityManager::class.java)
                ?.unregisterNetworkCallback(networkCallback)
            watching = false
        }
        main.removeCallbacks(syncRunnable)
        super.onStop()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    // -- change watching -------------------------------------------------------

    private var watching = false

    private val syncRunnable = Runnable { sync() }

    /**
     * Coalesces bursts into one redraw. Capabilities callbacks in particular can
     * fire several times in a row for a single join.
     */
    private fun scheduleSync() {
        main.removeCallbacks(syncRunnable)
        main.postDelayed(syncRunnable, 250)
    }

    private val proxyObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = scheduleSync()
    }

    /**
     * Latest values straight from the callback. Held because they beat polling
     * on both counts that matter here — the SSID isn't redacted, and they
     * describe the network we just joined rather than the one we left.
     */
    private var liveCaps: NetworkCapabilities? = null
    private var liveLinkProperties: LinkProperties? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(network: Network) {
            liveCaps = null
            liveLinkProperties = null
            scheduleSync()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            liveCaps = caps
            scheduleSync()
        }

        override fun onLinkPropertiesChanged(network: Network, props: LinkProperties) {
            liveLinkProperties = props
            scheduleSync()
        }
    }

    /** Callback-supplied identity when we have one, else a fresh poll. */
    private fun identity(): NetworkIdentity {
        val caps = liveCaps ?: return NetworkIdentity.current(this)
        return NetworkIdentity.of(this, caps, liveLinkProperties)
    }

    // -- actions ---------------------------------------------------------------

    /**
     * Turning the feature off stops the watcher and hands back any proxy DevTile
     * applied, so the device is left exactly as it would be if this app had never
     * run. A proxy set by hand elsewhere is still left alone.
     */
    private fun onFeatureToggled(on: Boolean) {
        // Same code the QS tile runs, so the two can't mean different things.
        io.execute {
            val summary = ProxyFeature.setEnabled(applicationContext, on)
            main.post {
                sync()
                toast(summary)
            }
        }
    }

    /**
     * Manual apply runs the same verification the automation does, so "Apply"
     * can't mean something weaker here than it does in the background.
     */
    private fun onApply() {
        val address = parsedInput() ?: return
        if (!requirePermission()) return

        toast("Checking $address…")
        io.execute {
            val probe = ProxyProbe.probe(null, address)
            main.post {
                if (probe.ok) {
                    commit(address, "Set $address by hand (${probe.summary})")
                } else {
                    store.lastAction = "$address: ${probe.summary} — not applied"
                    toast("Not applied — ${probe.summary}")
                    sync()
                }
            }
        }
    }

    private fun commit(address: ProxyAddress, note: String) {
        if (ProxySettings.apply(contentResolver, address)) {
            // Claim ownership, so the watcher may later clean this up.
            store.appliedByUs = address.toString()
            store.suppressedNetwork = ""
            store.lastAction = note
            toast("Proxy set to $address")
        } else {
            toast("Write refused by the system")
        }
        sync()
    }

    private fun onClear() {
        if (!requirePermission()) return
        val existing = ProxySettings.current(contentResolver)
        ProxySettings.clear(contentResolver)
        store.appliedByUs = ""
        // Keep the watcher from putting it straight back on this network.
        store.suppressedNetwork = identity().key
        store.lastAction = existing?.let { "Cleared $it by hand" } ?: "Cleared by hand"
        sync()
    }

    private fun onTest() {
        val address = parsedInput() ?: return
        probe(address)
    }

    private fun onBind() {
        val address = parsedInput() ?: return
        val identity = identity()
        if (!identity.isIdentified) {
            toast(identity.explain())
            return
        }

        // A name we don't know yet on a gateway we do is almost always the other
        // band of the same router. Offer to fold it in rather than guessing
        // either way: two routers really can share 192.168.1.1.
        val candidate = if (store.anyBindingFor(identity) == null) {
            store.mergeCandidateFor(identity)
        } else {
            null
        }
        val newName = identity.ssid
        if (candidate != null && newName != null) {
            AlertDialog.Builder(this)
                .setTitle("Same router?")
                .setMessage(
                    "\"$newName\" is on the same gateway as \"${candidate.displayName}\". " +
                        "Add this name to that binding instead of creating a second one?"
                )
                .setPositiveButton("Add to it") { _, _ ->
                    store.addAlias(candidate.key, newName)
                    commitBind(address)
                }
                .setNegativeButton("Keep separate") { _, _ -> commitBind(address) }
                .show()
            return
        }

        commitBind(address)
    }

    private fun commitBind(address: ProxyAddress) {
        val identity = identity()
        val binding = store.bind(identity, address)
        if (binding == null) {
            toast("${identity.label} already has ${ProxyStore.MAX_ADDRESSES} addresses")
            return
        }
        toast("$address bound to ${binding.displayName} (${binding.addresses.size} total)")
        expandedKeys += binding.key
        // Binding an address is a request to use it, so try straight away rather
        // than waiting for the next network change. This runs the same candidate
        // selection the watcher does, so the newly added address only wins if it
        // actually answers.
        runEvaluate()
    }

    /** Folds this binding's names and addresses into another row. */
    private fun chooseMergeTarget(binding: ProxyBinding) {
        val targets = store.bindings().filterNot { it.key == binding.key }
        if (targets.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Merge \"${binding.displayName}\" into")
            .setItems(targets.map { it.displayName }.toTypedArray()) { _, which ->
                val target = targets[which]
                store.merge(binding.key, target.key)
                expandedKeys -= binding.key
                toast("Merged into ${target.displayName}")
                runEvaluate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun onLocationButton() {
        when {
            !NetworkIdentity.hasLocationPermission(this) -> askForLocation()

            !NetworkIdentity.isLocationEnabled(this) ->
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
    }

    /**
     * Asks for location, or sends the user to App info when asking is pointless.
     *
     * Once "don't ask again" is set, requestPermissions returns immediately
     * without showing anything — so a button that only ever calls it looks broken.
     */
    private fun askForLocation() {
        val canPrompt = !store.locationAsked ||
            shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) ||
            shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION)

        if (canPrompt) {
            store.locationAsked = true
            requestLocation.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        } else {
            openAppInfo()
        }
    }

    private fun openAppInfo() {
        toast("Location is blocked — allow it under Permissions")
        startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null)
            )
        )
    }

    private fun runEvaluate() {
        // Explicit request, so an earlier manual "off" shouldn't block it.
        store.suppressedNetwork = ""
        lastActionText.text = "Working…"
        io.execute {
            val outcome = ProxyAutomation.evaluate(applicationContext)
            main.post {
                sync()
                toast(outcome.summary)
            }
        }
    }

    private fun probe(address: ProxyAddress, label: String = "$address") {
        toast("Testing $label…")
        io.execute {
            val result = ProxyProbe.probe(null, address)
            main.post { toast("$label: ${result.summary}") }
        }
    }

    // -- state -----------------------------------------------------------------

    private fun tintDot(color: Int) {
        (statusDotView.background as android.graphics.drawable.GradientDrawable).setColor(color)
    }

    private fun sync() {
        val granted = SecureSettings.canWrite(this)
        val stored = ProxySettings.current(contentResolver)
        val enabled = store.featureEnabled
        val identity = identity()

        headerHost.removeAllViews()
        headerHost.addView(brandHeader("A proxy for each Wi-Fi", !granted))

        statusEyebrowHost.removeAllViews()
        statusEyebrowHost.addView(
            eyebrow("Right now", if (enabled) null else "paused")
        )

        val saved = store.bindings()
        savedEyebrowHost.removeAllViews()
        savedEyebrowHost.addView(
            eyebrow(
                "Saved networks",
                if (saved.isEmpty()) "none" else "${saved.size}"
            )
        )

        bindButton.text = if (identity.isIdentified) {
            "Save for ${identity.label}"
        } else {
            "Save for this Wi-Fi"
        }

        featureSwitch.isChecked = enabled

        // Everything below the master switch is inert while it's off.
        listOf(applyButton, testButton, clearButton)
            .forEach { it.setEnabledVisibly(enabled) }
        input.isEnabled = enabled
        autoSwitch.isEnabled = enabled

        if (!enabled) {
            statusText.text = stored?.toString() ?: "no proxy"
            statusText.setTextColor(textDim())
            tintDot(textDim())
            wifiText.text = "Paused. Turn Proxy on to use per-Wi-Fi proxies" +
                (stored?.let { " — the device is still pointed at $it" } ?: "")
            locationButton.visibility = View.GONE
            renderActivity()
            // Still list them: the eyebrow says how many are saved, and showing
            // none underneath made that count look like a lie. They stay
            // manageable while the feature is paused.
            renderBindings(identity)
            return
        }

        // The value line is the proxy itself; everything explanatory goes below
        // it, so the one thing you came to check is never buried in a sentence.
        statusText.text = stored?.toString() ?: "not connected"
        statusText.setTextColor(if (stored != null) live() else textDim())
        tintDot(if (stored != null) live() else textDim())

        val bound = store.bindingFor(identity)
        val dormant = if (bound == null) store.anyBindingFor(identity) else null
        // Built as a list of lines rather than appendLine: a trailing newline
        // renders as an invisible extra row, which made this panel change height
        // between states that show the same amount of text.
        wifiText.text = buildList {
            if (!granted) add("WRITE_SECURE_SETTINGS not granted")

            // Only worth saying when the framework disagrees with what we stored,
            // which means it rejected the value.
            val effective = ProxySettings.effective(this@ProxyActivity)
            if (effective != (stored?.toString() ?: "none")) {
                add("The system rejected that value; in effect: $effective")
            }

            add(identity.explain())

            when {
                // "Nothing saved for this network" is not news when there is no
                // network; the line above already said it.
                !identity.isWifi -> Unit

                // Saved but switched off reads very differently from unsaved.
                dormant != null -> add("Switched off here — ${dormant.addresses.size} saved")

                bound == null -> add("Nothing saved for this network yet")

                else -> {
                    add("Saved for this network: ${bound.addresses.joinToString(", ")}")
                    // The saved list and the live proxy drift apart the moment you
                    // connect something by hand, and the watcher follows what's
                    // saved — so say so rather than letting it look like one value.
                    if (stored != null && stored !in bound.addresses) {
                        add("Connected to $stored — tap Save to add it here")
                    }
                }
            }
        }.joinToString("\n")

        // Only offer the prompt when there's something the user can actually fix.
        // With permission granted and location on, the name is withheld for a
        // reason no button here can change, so don't imply otherwise.
        val nameHidden = identity.isWifi && identity.ssid == null
        val fixable = when {
            // One label, whatever route it has to take underneath — a button that
            // renames itself as you look at it is worse than one that just works.
            !NetworkIdentity.hasLocationPermission(this) ->
                "Grant location to see Wi-Fi names"

            !NetworkIdentity.isLocationEnabled(this) -> "Turn on location services"
            else -> null
        }
        locationButton.visibility =
            if (nameHidden && fixable != null) View.VISIBLE else View.GONE
        // Nothing saved for a network we aren't on isn't news; don't say it.
        locationButton.text = fixable.orEmpty()

        bindButton.setEnabledVisibly(enabled && identity.isIdentified)
        bindButton.text = if (identity.isIdentified) {
            "Save for ${identity.label}"
        } else {
            "Save for this Wi-Fi"
        }

        autoSwitch.isChecked = store.autoApplyEnabled
        renderActivity()

        renderBindings(identity)
    }

    /** The last thing the automation did — an empty log still says so. */
    private fun renderActivity() {
        activityEyebrowHost.removeAllViews()
        activityEyebrowHost.addView(eyebrow("Activity"))
        val last = store.lastAction
        lastActionText.text = last.ifEmpty { "Nothing yet" }
        lastActionText.setTextColor(textDim())
    }

    private fun renderBindings(identity: NetworkIdentity) {
        bindingList.removeAllViews()
        val bindings = store.bindings()
        if (bindings.isEmpty()) {
            // An empty screen is an invitation to act, not a shrug.
            bindingList.addView(
                panelBox().apply {
                    addView(
                        body("No networks saved yet. Enter a proxy above and save it for the Wi-Fi you're on.")
                            .apply { setPadding(0, dp(Space.ROW), 0, dp(Space.ROW)) }
                    )
                }
            )
            return
        }

        // Several rows can match one network (a dual-band router matches on
        // gateway under two names). Only the one match() actually selects is
        // marked connected; the rest are called out as shadowed rather than all
        // lighting up as if each were in use.
        val selected = store.bindingFor(identity)
        val active = ProxySettings.current(contentResolver)

        bindings.forEach { binding ->
            val isSelected = selected != null && binding.key == selected.key
            // Only shadowed if another binding actually won. With the only
            // match switched off nothing wins, and claiming otherwise printed
            // "ignored in favour of null".
            val shadowed = selected != null && !isSelected && binding.matches(identity)
            val expanded = binding.key in expandedKeys

            val row = panelBox().apply {
                // A switched-off network is still listed, just visibly dormant.
                alpha = if (binding.enabled) 1f else 0.5f
            }

            // Title and summary in a column that expands on tap; the enable
            // switch sits outside it so the two gestures can't collide.
            val textColumn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setOnClickListener {
                    if (expanded) expandedKeys -= binding.key
                    else expandedKeys += binding.key
                    sync()
                }
            }

            textColumn.addView(
                title(buildString {
                    append(if (expanded) "▾   " else "▸   ")
                    append(binding.displayName)
                }).apply {
                    textSize = 16f
                    if (isSelected) setTextColor(live())
                }
            )

            // The proxy actually in use is the useful thing at a glance; the
            // gateway that matched is plumbing.
            // Only the selected binding may claim an address is in use. Another
            // network's binding can list the same address without it being that
            // binding driving the current proxy.
            val inUse = if (isSelected) binding.addresses.firstOrNull { it == active } else null
            val count = binding.addresses.size
            val plural = if (count == 1) "address" else "addresses"
            textColumn.addView(
                value(
                    when {
                        !binding.enabled -> "off · $count $plural"
                        inUse != null -> "$inUse · connected"
                        else -> "$count $plural"
                    },
                    if (inUse != null) live() else textDim()
                ).apply { textSize = 12f },
                rowParams(topMargin = dp(2)).apply { marginStart = dp(Space.PANEL) }
            )

            row.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        textColumn,
                        LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                        )
                    )
                    addView(
                        SwitchCompat(this@ProxyActivity).apply {
                            isChecked = binding.enabled
                            contentDescription = "Use proxy on ${binding.displayName}"
                            setOnClickListener {
                                store.setEnabled(binding.key, isChecked)
                                toast(
                                    if (isChecked) "${binding.displayName} on"
                                    else "${binding.displayName} off"
                                )
                                // Act on it now rather than at the next network
                                // change: switching off should drop the proxy.
                                runEvaluate()
                            }
                        }
                    )
                }
            )

            if (shadowed) {
                row.addView(TextView(this).apply {
                    text = "Also matches this network — ignored in favour of " +
                        "\"${selected?.label}\". Re-bind to merge."
                    textSize = 12f
                    alpha = 0.7f
                })
            }

            if (expanded) {
                binding.addresses.forEach { address ->
                    row.addView(addressRow(binding, address, isSelected && address == active))
                }
                if (store.bindings().size > 1) {
                    row.addView(
                        ghostButton("Merge into another network") { chooseMergeTarget(binding) },
                        rowParams(topMargin = dp(Space.TIGHT))
                    )
                }
                row.addView(
                    ghostButton("Forget this network", danger()) {
                        store.delete(binding.key)
                        expandedKeys -= binding.key
                        sync()
                    },
                    rowParams(topMargin = dp(Space.ROW))
                )
            }

            bindingList.addView(row, rowParams(topMargin = dp(Space.ROW)))
        }
    }

    /**
     * One candidate address: the value, whether it's the one currently in use,
     * and icon buttons to edit or drop it.
     */
    private fun addressRow(
        binding: ProxyBinding,
        address: ProxyAddress,
        isActive: Boolean
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(10), 0, 0)

        addView(
            value(address.toString(), if (isActive) live() else textColor()).apply {
                textSize = 14f
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        addView(iconButton(R.drawable.ic_edit, "Edit") { editAddress(binding, address) })
        addView(iconButton(R.drawable.ic_delete, "Delete") {
            store.removeAddress(binding.key, address)
            toast("Removed $address")
            sync()
        })
    }

    private fun iconButton(iconRes: Int, description: String, onClick: () -> Unit) =
        ImageButton(this).apply {
            setImageResource(iconRes)
            contentDescription = description
            background = null
            ImageViewCompat.setImageTintList(
                this, android.content.res.ColorStateList.valueOf(textDim())
            )
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                .apply { marginStart = dp(2) }
            setOnClickListener { onClick() }
        }

    /** Edits one address in place, keeping its position in the candidate list. */
    private fun editAddress(binding: ProxyBinding, address: ProxyAddress) {
        val field = EditText(this).apply {
            setText(address.toString())
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle("Edit address")
            .setView(field)
            .setPositiveButton("Save") { _, _ ->
                val result = ProxyAddress.parse(field.text.toString())
                val parsed = result.address
                if (parsed == null) {
                    toast(result.error ?: "Invalid address")
                } else {
                    store.replaceAddress(binding.key, address, parsed)
                    sync()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun applyBinding(binding: ProxyBinding) {
        if (!requirePermission()) return
        toast("Trying ${binding.addresses.size} address(es)…")
        io.execute {
            val outcome = ProxyAutomation.applyChecked(
                applicationContext, store, contentResolver, binding, null,
                because = binding.label
            )
            main.post {
                sync()
                toast(outcome.summary)
            }
        }
    }

    // -- helpers ---------------------------------------------------------------

    /** Null (and a toast) when the field doesn't hold a usable address. */
    private fun parsedInput(): ProxyAddress? {
        val result = ProxyAddress.parse(input.text.toString())
        result.error?.let { toast(it) }
        return result.address
    }

    private fun requirePermission(): Boolean {
        if (SecureSettings.canWrite(this)) return true
        toast("WRITE_SECURE_SETTINGS not granted — see the main screen")
        return false
    }

    private fun buttonInRow(marginStart: Int = 0) = LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
    ).apply {
        this.marginStart = marginStart
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun toast(text: String) =
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
