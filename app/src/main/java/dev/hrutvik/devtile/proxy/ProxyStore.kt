package dev.hrutvik.devtile.proxy

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The proxies remembered for one network.
 *
 * [addresses] is a candidate list, not a single value, because the machine
 * running the proxy moves: a laptop on the 2.4GHz band answers on one address
 * and on 5GHz answers on another, while the phone stays on one network the whole
 * time. Rather than making that the user's problem, all the candidates are
 * recorded and the reachable one is chosen at apply time.
 *
 * Both identifiers are recorded when available: [ssid] is the readable one but
 * needs location and only works in the foreground, while [gateway] keeps working
 * with location denied and inside the watcher. See [NetworkIdentity].
 */
data class ProxyBinding(
    /**
     * Every Wi-Fi name this binding answers to.
     *
     * A list because a dual-band router is one network to its owner and two
     * names to Android: "Home" and "Home-5G" share a gateway, a proxy
     * and an owner's intent. Keeping the names together means one row to edit
     * instead of two identical ones.
     *
     * Empty when only a gateway is known.
     */
    val ssids: List<String>,
    val gateway: String?,
    val label: String,
    val addresses: List<ProxyAddress>,
    val exclusions: String = "",
    /**
     * Whether the automation may act on this network at all.
     *
     * Lets a network be remembered but dormant — the office proxy stays on file
     * while you're at home, without deleting it and retyping it on Monday.
     */
    val enabled: Boolean = true
) {

    /** Stable identity for insert/replace/delete. */
    val key: String get() = ssids.firstOrNull() ?: gateway ?: label

    /** Every name this row covers, or the gateway label when it has none. */
    val displayName: String
        get() = ssids.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: label

    /**
     * The SSID is authoritative whenever it's readable.
     *
     * A dual-band router advertises two names over one gateway, and those are
     * two different networks as far as the user is concerned — worth different
     * proxies. So the gateway is strictly a *fallback* for when the name is
     * withheld, never an additional way to match: treating it as one would make
     * "Home-5G" match a binding made for "Home".
     */
    fun matches(identity: NetworkIdentity): Boolean = when {
        identity.ssid != null -> identity.ssid in ssids
        identity.gateway != null -> gateway == identity.gateway
        else -> false
    }

}

/**
 * Persists the network -> proxy bindings and the automation preferences.
 *
 * Plain SharedPreferences holding a JSON array. The dataset is a handful of
 * rows edited by hand, so a database (or a serialization dependency) would cost
 * more than it returns.
 */
class ProxyStore(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences("proxy", Context.MODE_PRIVATE)

    /**
     * Master switch for the whole proxy feature.
     *
     * Distinct from [autoApplyEnabled], which only stops the watcher and leaves
     * whatever proxy is currently applied in place. Turning the feature off means
     * DevTile stops touching the device proxy at all.
     */
    var featureEnabled: Boolean
        get() = prefs.getBoolean(KEY_FEATURE, true)
        set(value) = prefs.edit().putBoolean(KEY_FEATURE, value).apply()

    var autoApplyEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_APPLY, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_APPLY, value).apply()

    /**
     * Whether we've ever shown the location prompt.
     *
     * Needed because a not-yet-granted permission with no rationale flag is
     * ambiguous: it means either "never asked" (the prompt will appear) or
     * "user ticked don't ask again" (requestPermissions returns silently and the
     * only way in is App info).
     */
    var locationAsked: Boolean
        get() = prefs.getBoolean(KEY_LOCATION_ASKED, false)
        set(value) = prefs.edit().putBoolean(KEY_LOCATION_ASKED, value).apply()

    /** Last thing the watcher did, surfaced in the UI so the automation isn't opaque. */
    var lastAction: String
        get() = prefs.getString(KEY_LAST_ACTION, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_LAST_ACTION, value).apply()

    /**
     * The proxy DevTile itself last wrote, as "host:port".
     *
     * The automation clears only its own work. Without this it would happily
     * wipe a proxy you set by hand the moment it noticed the network had no
     * binding — which is exactly what it did before this existed.
     */
    var appliedByUs: String
        get() = prefs.getString(KEY_APPLIED_BY_US, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_APPLIED_BY_US, value).apply()

    /**
     * A network the user has explicitly cleared the proxy on, as
     * [NetworkIdentity.key].
     *
     * Without this the tile is useless while auto-apply is on: you clear the
     * proxy, the watcher notices the proxy no longer matches the binding, and
     * puts it straight back. A manual clear therefore suppresses re-applying
     * until the network actually changes — or until you apply something yourself.
     */
    var suppressedNetwork: String
        get() = prefs.getString(KEY_SUPPRESSED, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_SUPPRESSED, value).apply()

    fun bindings(): List<ProxyBinding> {
        val raw = prefs.getString(KEY_BINDINGS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i -> parse(array.optJSONObject(i)) }
                .sortedBy { it.displayName.lowercase() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun parse(o: JSONObject?): ProxyBinding? {
        if (o == null) return null
        // Rows written before aliases existed carry a single "ssid".
        val ssids = mutableListOf<String>()
        val names = o.optJSONArray("ssids")
        if (names != null) {
            for (i in 0 until names.length()) {
                names.optString(i).takeIf { it.isNotEmpty() }?.let { ssids += it }
            }
        } else {
            o.optString("ssid").takeIf { it.isNotEmpty() }?.let { ssids += it }
        }
        val gateway = o.optString("gateway").ifEmpty { null }
        if (ssids.isEmpty() && gateway == null) return null

        // Rows written before multiple addresses existed carry a single
        // host/port pair; read either shape.
        val addresses = mutableListOf<ProxyAddress>()
        val list = o.optJSONArray("addresses")
        if (list != null) {
            for (i in 0 until list.length()) {
                val entry = list.optJSONObject(i) ?: continue
                val host = entry.optString("host").ifEmpty { null } ?: continue
                val port = entry.optInt("port").takeIf { it in 1..65535 } ?: continue
                addresses += ProxyAddress(host, port)
            }
        } else {
            val host = o.optString("host").ifEmpty { null }
            val port = o.optInt("port").takeIf { it in 1..65535 }
            if (host != null && port != null) addresses += ProxyAddress(host, port)
        }
        if (addresses.isEmpty()) return null

        return ProxyBinding(
            ssids = ssids.distinct(),
            gateway = gateway,
            label = o.optString("label")
                .ifEmpty { ssids.firstOrNull() ?: "Wi-Fi at $gateway" },
            addresses = addresses.distinct().take(MAX_ADDRESSES),
            exclusions = o.optString("exclusions"),
            // Absent in rows written before per-network toggles existed.
            enabled = o.optBoolean("enabled", true)
        )
    }

    /** What the current network resolves to. */
    sealed interface Match {
        data class Single(val binding: ProxyBinding) : Match

        /**
         * Several bindings fit. Only reachable when the Wi-Fi name is withheld
         * and two bindings share a gateway — i.e. exactly the dual-band case
         * where the name is the only thing that could tell them apart.
         */
        data class Ambiguous(val candidates: List<ProxyBinding>) : Match

        /**
         * No row knows this Wi-Fi name, but exactly one sits on this gateway —
         * so it is very likely the other band of a router already bound.
         *
         * Offered for use *provisionally*: the caller may apply it, and should
         * record the name as an alias only once one of its proxies has actually
         * answered. That proof is what makes zero-touch adoption safe — a café
         * that happens to reuse 192.168.1.1 won't have a home proxy answering,
         * so nothing is applied and nothing is written.
         */
        data class Adoptable(val binding: ProxyBinding) : Match

        data object None : Match
    }

    fun match(identity: NetworkIdentity): Match {
        // Disabled rows are invisible to the automation, which also means they
        // can't make an otherwise clear situation ambiguous.
        val enabled = bindings().filter { it.enabled }
        val hits = enabled.filter { it.matches(identity) }
        if (hits.size == 1) return Match.Single(hits.first())
        if (hits.size > 1) return Match.Ambiguous(hits)

        // Nothing answers to this name. The other band of a bound router looks
        // exactly like this, so adopt it provisionally when it's unambiguous.
        val gateway = identity.gateway
        if (identity.ssid != null && gateway != null) {
            val sameGateway = enabled.filter { it.gateway == gateway }
            if (sameGateway.size == 1) return Match.Adoptable(sameGateway.first())
            if (sameGateway.size > 1) return Match.Ambiguous(sameGateway)
        }
        return Match.None
    }

    /** The binding that will be used for this network, or null. */
    fun bindingFor(identity: NetworkIdentity): ProxyBinding? =
        when (val m = match(identity)) {
            is Match.Single -> m.binding
            is Match.Adoptable -> m.binding
            else -> null
        }

    /**
     * Any binding for this network, enabled or not. For display and for telling
     * "nothing bound here" apart from "bound but switched off".
     */
    fun anyBindingFor(identity: NetworkIdentity): ProxyBinding? =
        bindings().firstOrNull { it.matches(identity) }

    /**
     * A binding that doesn't answer to this network's name but sits on the same
     * gateway — i.e. very probably the other band of the same router. Offered as
     * a merge rather than merged silently, because two routers can share
     * 192.168.1.1 without being the same network.
     */
    fun mergeCandidateFor(identity: NetworkIdentity): ProxyBinding? {
        val gateway = identity.gateway ?: return null
        if (identity.ssid == null) return null
        return bindings().firstOrNull { !it.matches(identity) && it.gateway == gateway }
    }

    /** Folds [fromKey] into [intoKey]: names and addresses union, [fromKey] goes. */
    fun merge(fromKey: String, intoKey: String) {
        val all = bindings()
        val from = all.firstOrNull { it.key == fromKey } ?: return
        val into = all.firstOrNull { it.key == intoKey } ?: return
        val merged = into.copy(
            ssids = (into.ssids + from.ssids).distinct(),
            gateway = into.gateway ?: from.gateway,
            addresses = (into.addresses + from.addresses).distinct().take(MAX_ADDRESSES)
        )
        persist(all.filterNot { it.key == fromKey || it.key == intoKey } + merged)
    }

    fun addAlias(key: String, ssid: String) {
        persist(
            bindings().map {
                if (it.key == key) it.copy(ssids = (it.ssids + ssid).distinct()) else it
            }
        )
    }

    fun setEnabled(key: String, enabled: Boolean) {
        persist(bindings().map { if (it.key == key) it.copy(enabled = enabled) else it })
    }

    /**
     * Adds [address] to the binding for [identity], creating the binding if
     * needed. Existing addresses are kept — that's the point of the list — up to
     * [MAX_ADDRESSES]. Returns null if the list is already full.
     *
     * Replaces by [ProxyBinding.key] only. Two SSIDs on a shared gateway stay
     * two separate bindings, because they are two networks the user may well want
     * different proxies on. Any identifier the existing row was missing is filled
     * in on the way through, so a binding gets better at matching over time.
     */
    fun bind(
        identity: NetworkIdentity,
        address: ProxyAddress,
        exclusions: String = ""
    ): ProxyBinding? {
        // Target a disabled row too: binding an address is a request to use it,
        // so it re-enables the network rather than silently doing nothing.
        val existing = anyBindingFor(identity)
        val merged = when {
            existing == null -> listOf(address)
            address in existing.addresses -> existing.addresses
            existing.addresses.size >= MAX_ADDRESSES -> return null
            else -> existing.addresses + address
        }

        val binding = existing?.copy(
            ssids = (existing.ssids + listOfNotNull(identity.ssid)).distinct(),
            gateway = existing.gateway ?: identity.gateway,
            addresses = merged,
            exclusions = exclusions.ifEmpty { existing.exclusions },
            enabled = true
        ) ?: ProxyBinding(
            ssids = listOfNotNull(identity.ssid),
            gateway = identity.gateway,
            label = identity.label,
            addresses = merged,
            exclusions = exclusions
        )

        persist(bindings().filterNot { it.key == binding.key } + binding)
        return binding
    }

    /** Replaces one address in a binding, keeping its position in the list. */
    fun replaceAddress(key: String, old: ProxyAddress, new: ProxyAddress) {
        val updated = bindings().map { binding ->
            if (binding.key != key) return@map binding
            val addresses = binding.addresses
                .map { if (it == old) new else it }
                .distinct()
            binding.copy(addresses = addresses)
        }
        persist(updated)
    }

    /** Drops one address, and the whole binding once its last address is gone. */
    fun removeAddress(key: String, address: ProxyAddress) {
        val updated = bindings().mapNotNull { binding ->
            if (binding.key != key) return@mapNotNull binding
            val addresses = binding.addresses - address
            if (addresses.isEmpty()) null else binding.copy(addresses = addresses)
        }
        persist(updated)
    }

    fun delete(key: String) = persist(bindings().filterNot { it.key == key })

    private fun persist(bindings: List<ProxyBinding>) {
        val array = JSONArray()
        bindings.forEach { binding ->
            val addresses = JSONArray()
            binding.addresses.forEach {
                addresses.put(JSONObject().put("host", it.host).put("port", it.port))
            }
            array.put(
                JSONObject()
                    .put("ssids", JSONArray(binding.ssids))
                    .put("gateway", binding.gateway ?: "")
                    .put("label", binding.label)
                    .put("addresses", addresses)
                    .put("exclusions", binding.exclusions)
                    .put("enabled", binding.enabled)
            )
        }
        prefs.edit().putString(KEY_BINDINGS, array.toString()).apply()
    }

    companion object {
        /** Enough for a laptop that roams between a few addresses, not a subnet scan. */
        const val MAX_ADDRESSES = 5

        private const val KEY_BINDINGS = "bindings"
        private const val KEY_FEATURE = "feature_enabled"
        private const val KEY_AUTO_APPLY = "auto_apply"
        private const val KEY_LAST_ACTION = "last_action"
        private const val KEY_APPLIED_BY_US = "applied_by_us"
        private const val KEY_SUPPRESSED = "suppressed_network"
        private const val KEY_LOCATION_ASKED = "location_asked"
    }
}
