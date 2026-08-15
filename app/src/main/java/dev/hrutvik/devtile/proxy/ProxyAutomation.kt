package dev.hrutvik.devtile.proxy

import android.content.ContentResolver
import android.content.Context
import android.net.Network
import android.util.Log
import dev.hrutvik.devtile.SecureSettings

/**
 * The rule that decides what the proxy should be for the network we're on.
 *
 * Shared by the background job, the QS tile, and the manual apply paths, so the
 * automatic and manual behaviour can't drift apart.
 *
 * Blocking (it may probe a socket). Never call from the main thread.
 */
object ProxyAutomation {

    /**
     * Outcome, phrased for display — this is what the UI shows as "last action".
     *
     * [settled] means the proxy now matches what the bindings ask for, whether or
     * not anything moved. False means we wanted a different state and couldn't
     * reach it — an unreachable proxy, a refused write, an ambiguous network — so
     * the caller should let a later network event try again rather than treating
     * the situation as resolved.
     */
    data class Outcome(
        val summary: String,
        val changed: Boolean,
        val settled: Boolean = true
    )

    fun evaluate(context: Context, network: Network? = null): Outcome {
        val store = ProxyStore(context)
        val cr = context.contentResolver

        // Master switch. Everything downstream — matching, probing, applying,
        // clearing — sits behind this, so "off" means DevTile does not touch the
        // device proxy at all.
        if (!store.featureEnabled) {
            return Outcome("Proxy feature is off", changed = false)
        }

        val existing = ProxySettings.current(cr)

        // Stored vs in-effect can differ: the framework re-parses what we wrote
        // and silently drops anything it won't accept. Log both, so a proxy that
        // "is set" but isn't working is diagnosable.
        Log.i(
            SecureSettings.TAG,
            "proxy state: stored=${existing ?: "none"} effective=${ProxySettings.effective(context)}"
        )

        val identity = NetworkIdentity.current(context, network)
        val outcome = when {
            !identity.isWifi ->
                // Off Wi-Fi entirely. A LAN proxy is certainly unreachable now,
                // so drop it rather than leave the device pointed at nothing.
                clearIfSet(store, cr, existing, "Not on Wi-Fi")

            !identity.isIdentified ->
                Outcome("On Wi-Fi but can't identify it — left proxy alone", false, settled = false)

            else -> when (val m = store.match(identity)) {
                is ProxyStore.Match.None ->
                    // Distinguish "nothing bound here" from "bound but switched
                    // off", so a dormant network doesn't read as a missing one.
                    clearIfSet(
                        store,
                        cr,
                        existing,
                        if (store.anyBindingFor(identity) != null) {
                            "${identity.label} is switched off for proxying"
                        } else {
                            "No proxy bound to ${identity.label}"
                        }
                    )

                is ProxyStore.Match.Ambiguous ->
                    // Several bindings share this gateway and the name is hidden,
                    // so nothing here can say which network this is. Refusing
                    // used to be the safe answer, but there's better evidence
                    // available: try every candidate's proxies and take the one
                    // that answers. A proxy responding on this LAN is proof we
                    // can reach it, which is the only thing that actually matters
                    // — stronger than any guess about which SSID we're on.
                    applyFirstReachable(
                        context, store, cr, m.candidates, network,
                        because = "${m.candidates.size} networks share gateway " +
                            "${identity.gateway}"
                    )

                is ProxyStore.Match.Adoptable -> when {
                    store.suppressedNetwork == identity.key ->
                        Outcome(
                            "${identity.label}: proxy off by hand, not re-applying",
                            false
                        )

                    else -> {
                        // Same gateway, unknown name: almost certainly the other
                        // band of this router. Try it, and only write the name
                        // onto the binding once a proxy there actually answered —
                        // proof, rather than a guess about the gateway.
                        val outcome = applyChecked(
                            context, store, cr, m.binding, network,
                            because = identity.label
                        )
                        val proven = outcome.settled &&
                            ProxySettings.current(cr) != null
                        if (proven && identity.ssid != null) {
                            store.addAlias(m.binding.key, identity.ssid)
                            outcome.copy(
                                summary = outcome.summary +
                                    " — learned ${identity.ssid} is the same router"
                            )
                        } else {
                            outcome
                        }
                    }
                }

                is ProxyStore.Match.Single -> when {
                    // Cleared by hand on this network — respect that until the
                    // network changes, or the tile would be undone the moment
                    // it's used.
                    store.suppressedNetwork == identity.key ->
                        Outcome(
                            "${identity.label}: proxy off by hand, not re-applying",
                            false
                        )

                    else -> applyChecked(
                        context, store, cr, m.binding, network,
                        because = identity.label
                    )
                }
            }
        }

        store.lastAction = outcome.summary
        Log.i(SecureSettings.TAG, "proxy automation: ${outcome.summary}")
        return outcome
    }

    /**
     * Applies the first address in [binding] that actually answers.
     *
     * Verification isn't optional here — with several candidates it *is* the
     * selection mechanism. The address already in place is tried first, so a
     * working setup isn't churned just because another candidate sits earlier in
     * the list.
     */
    fun applyChecked(
        context: Context,
        store: ProxyStore,
        cr: ContentResolver,
        binding: ProxyBinding,
        network: Network?,
        because: String
    ): Outcome = applyFirstReachable(context, store, cr, listOf(binding), network, because)

    /**
     * Applies the first address across [bindings] that answers.
     *
     * Takes a list rather than one binding so an ambiguous gateway can be settled
     * by evidence: whichever network we are really on, the proxy that responds is
     * the one we can use. Exclusions travel with the address's own binding.
     */
    fun applyFirstReachable(
        context: Context,
        store: ProxyStore,
        cr: ContentResolver,
        bindings: List<ProxyBinding>,
        network: Network?,
        because: String
    ): Outcome {
        val existing = ProxySettings.current(cr)
        val candidates = bindings
            .flatMap { b -> b.addresses.map { b to it } }
            .distinctBy { it.second }
            .sortedByDescending { it.second == existing }
        val failures = mutableListOf<String>()

        for ((owner, address) in candidates) {
            val probe = ProxyProbe.probe(network, address)
            if (!probe.ok) {
                failures += "$address ${probe.summary}"
                continue
            }

            if (address == existing) {
                store.appliedByUs = address.toString()
                return Outcome("$because: $address still answering", false)
            }

            return if (ProxySettings.apply(cr, address, owner.exclusions)) {
                store.appliedByUs = address.toString()
                // A proxy is on again, so an earlier manual "off" no longer applies.
                store.suppressedNetwork = ""
                val tried = if (failures.isEmpty()) "" else " (skipped ${failures.size})"
                Outcome("$because: proxy set to $address$tried", true)
            } else {
                Outcome(
                    "Couldn't write proxy — WRITE_SECURE_SETTINGS missing",
                    false,
                    settled = false
                )
            }
        }

        // Nothing answered. Committing an unreachable proxy is how a device loses
        // all connectivity with nothing pointing at why, so leave it off — and
        // stay unsettled so a later event retries in case one comes up.
        return clearIfSet(
            store,
            cr,
            ProxySettings.current(cr),
            "$because: none of ${candidates.size} answering — ${failures.joinToString("; ")}"
        ).copy(settled = false)
    }

    /**
     * Clears only a proxy DevTile applied. Anything set by hand is left where it
     * is — automation that silently undoes your manual work is worse than
     * automation that does nothing.
     */
    private fun clearIfSet(
        store: ProxyStore,
        cr: ContentResolver,
        existing: ProxyAddress?,
        why: String
    ): Outcome = when {
        existing == null -> Outcome("$why — no proxy set", false)

        existing.toString() != store.appliedByUs ->
            Outcome("$why — left $existing alone, it wasn't set by DevTile", false)

        ProxySettings.clear(cr) -> {
            store.appliedByUs = ""
            Outcome("$why — cleared $existing", true)
        }

        else -> Outcome("$why — couldn't clear proxy", false, settled = false)
    }
}
