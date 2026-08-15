# Dev Tiles

Quick Settings tiles for the developer flags you actually toggle, plus a
per-network HTTP proxy. Pick whichever you add to your QS panel:

| Tile | Writes |
| --- | --- |
| Dev mode | `development_settings_enabled` + `adb_enabled` |
| Developer options | `development_settings_enabled` |
| USB debugging | `adb_enabled` (+ turns dev options on when enabling) |
| Wireless debugging | `adb_wifi_enabled` (+ turns dev options on when enabling) |
| Proxy | the device HTTP proxy — see below |

Enabling and disabling are deliberately **not** symmetric. USB and wireless
debugging both need Developer options on, so switching them on switches that on
too; switching them off leaves it alone. Tearing Developer options down on the
way out would close the settings screen you were most likely heading for.

Wireless debugging is Android 11+, and its tile reports "Needs Android 11" as
unavailable below that. Writing the flag genuinely starts the daemon —
`dumpsys adb` confirms it:

```
adb_wifi={ enabled=true  network_ssid="Home-5G"  is_trusted_network=true  tls_port=45557 }
```

Pairing is separate, though: a first-time host still needs a pairing code from
the Settings screen. The tile turns the daemon on and off, not pairing.

## Design

The app reads as an **instrument panel**, because that is what it is: DevTile
exists precisely because Android won't tell you the true state of these switches,
and everything here has been built on verifying rather than assuming.

Three rules do most of the work:

- **Labels are proportional; every value is monospace.** Addresses, ports,
  settings keys and adb commands all came out of a shell, and they look like it.
- **Structure is condensed, tracked, upper case. Content never is.** Section
  eyebrows shout so the rows don't have to, and buttons stay sentence case.
- **Brand and state are separate colour scales**, so an accent-coloured control
  can never be misread as "this is on".

| Token | Pure black | Light |
| --- | --- | --- |
| `ink` (window) | `#000000` | `#FFFFFF` |
| `panel` | `#0D0F10` | `#F4F6F8` |
| `edge` | `#1C2022` | `#E2E7EB` |
| `text` / `text_dim` | `#ECEFF1` / `#7C878C` | `#10171C` / `#5E6B72` |
| `live` | `#3DDC97` | `#00A868` |
| `attention` | `#FFB454` | `#B06A00` |
| `danger` | `#FF6B6B` | `#C8372D` |
| `accent` | `#7AA2FF` | `#3B5BDB` |

Dark is true `#000000` so AMOLED pixels are actually off. Both themes come from
`values/` and `values-night/` via a DayNight theme, so there is not a single
light-or-dark branch in the Kotlin — `Ui.kt` reads colours as resources.

The accent is periwinkle rather than the teal it started as. Teal-on-black is the
house style of every generated dark UI, and a cool blue leaves green free to mean
*live* — which matters more here than a brand colour does.

**The one piece of theatre**: the `< >` in the wordmark sits in the accent
normally and turns amber when something needs you, so the identity itself reports
health. Everything else is kept quiet on purpose. Section eyebrows carry a live
readout (`SWITCHES · 2/3 on`, `SAVED NETWORKS · 3`) so structure states something
true rather than just naming the panel below it.

### Icons

Tile glyphs are drawn on one 24dp grid at a single stroke weight, because a QS
tile tints them monochrome at about 24dp and anything fussier turns to mud:

| Tile | Glyph |
| --- | --- |
| Dev mode | the bracket mark |
| Developer options | tuner sliders — it used to share the bracket mark, which made two tiles in one panel indistinguishable |
| USB debugging | the USB trident |
| Wireless debugging | broadcast arcs rising from the device |
| Proxy | a relay: traffic arriving at a hop and leaving it, rather than generic swap arrows |

The launcher icon is adaptive (with a `monochrome` layer for themed icons on
Android 13+) plus a self-contained vector for API 24–25, which need no PNGs. A
grid texture was tried on the background and removed: invisible at launcher size
is cost without effect.

## Install

Grab the latest [release](https://github.com/hsj51/DevTile/releases), take the
`-setup.zip`, unzip, and run `./setup.sh` (or `setup.cmd`). It installs the APK
sitting beside it and grants the permission below in one go.

Building it yourself is the same as ever:

```bash
./gradlew :app:installDebug
```

## Builds are made for you

| Workflow | Fires on | Leaves behind |
| --- | --- | --- |
| Dev build | every push and PR | two 30-day artifacts: the bare APK, and the setup bundle |
| Release | pushing a `v*` tag | a GitHub release with `DevTile-<v>.apk` and `DevTile-<v>-setup.zip` |

Cut a release by tagging, so it is pinned to a commit that exists in the repo:

```bash
git tag -a v1.1.0 -m "DevTile 1.1.0" && git push origin v1.1.0
```

There is a `workflow_dispatch` button too, for when you want a build without a
tag ready.

Dev builds are artifacts rather than releases on purpose — a release per push
would bury the ones you meant to publish. `versionCode` comes from the run
number on dev builds and from the version numbers on releases, so it only ever
climbs.

### Why the signing key is committed

`keystore/devtile.jks` is in the repo, password and all. That is normally a
mistake; here it is the point. Android refuses to update an app whose signature
changed, and uninstalling to get around that **drops the
`WRITE_SECURE_SETTINGS` grant and every saved network** — the two things that
are annoying to set up again. A fixed key means any build, from anyone's
machine or from CI, installs straight over any other.

It guards nothing: the app is not on Play, and anyone who wants a DevTile-signed
APK can build one from this source anyway. If you fork this and it ever does go
somewhere that matters, set `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`
and `KEY_PASSWORD` as repo secrets — the workflows pick them up and ignore the
committed key, no code change needed.

## Grant the permission (required)

Both flags live in `Settings.Global` and are protected by
`WRITE_SECURE_SETTINGS`, a `signature|privileged` permission. An ordinary APK
cannot get it from a runtime prompt — it has to be granted from a shell:

```bash
adb shell pm grant dev.hrutvik.devtile android.permission.WRITE_SECURE_SETTINGS
```

Rooted device, no cable:

```bash
su -c "pm grant dev.hrutvik.devtile android.permission.WRITE_SECURE_SETTINGS"
```

Until it's granted, the tiles render as `STATE_UNAVAILABLE` with the subtitle
"Grant via adb", and tapping one just opens the Developer options screen.

Verify:

```bash
adb shell dumpsys package dev.hrutvik.devtile | grep WRITE_SECURE_SETTINGS
```

## Adding the tiles

- Android 13+: open the app and tap one of the "Add … tile" buttons
  (`StatusBarManager.requestAddTileService`).
- Older versions: pull down QS → edit (pencil) → drag the tile in.

**Long-pressing a tile** opens DevTile — the Proxy tile opens the proxy manager,
the rest open the main screen. That needs an activity declaring
`ACTION_QS_TILE_PREFERENCES` *with* `category.DEFAULT`; without the category the
implicit intent skips your activity, and without the filter entirely SystemUI
falls back to the App info page.

## Flipping from inside the app

The app screen has switches for **Developer options**, **USB debugging** and
**Wireless debugging**. They write the same key groups as the tiles, so the two
paths can't disagree, and the screen watches those keys so a change made from a
tile or from Settings shows up without leaving the screen.

These are the fast path. A tile tap has to bind this app's process first (see
below); by the time this screen is open the process is already warm, so flipping
from here lands immediately.

## Proxy, bound to your Wi-Fi

**"Proxy feature" is a master switch**, and everything sits behind it: matching,
probing, applying, clearing, the watcher service and its notification, and the
Proxy tile (which reads "Feature off" as unavailable). Turning it off also hands
back any proxy DevTile applied, so the device is left as if the app had never
run — a proxy you set by hand elsewhere is still left alone:

```
Feature turned off — cleared 192.168.1.200:8888
```

That is stronger than turning off "Auto-apply on network change", which only
stops the watcher and leaves the current proxy in place.

Ported from [android-proxy-toggle](https://github.com/theappbusiness/android-proxy-toggle)
and extended. Same three keys the upstream app writes — `http_proxy` plus the
`global_http_proxy_host` / `global_http_proxy_port` pair ConnectivityService
actually reads — under the `WRITE_SECURE_SETTINGS` grant this app already holds.

Two things added on top:

**Hostnames, not just IPs.** Upstream validates input as an IPv4 literal, but
that is its own input rule, not a platform limit — verified on Android 17 by
writing a name and reading back `ConnectivityManager.getDefaultProxy()`:

```
stored=proxy.corp.example.com:3128  effective=proxy.corp.example.com:3128
```

So `ProxyAddress.parse` also accepts a DNS name, with or without a scheme or
trailing path, and defaults the port to 8888:

```
192.168.1.200:8888
proxy.corp.example.com:3128
http://proxy.corp.example.com:8080/
proxy                       -> proxy:8888
```

**A proxy per Wi-Fi network.** Bind an address to the SSID you're on, and
DevTile applies it whenever you rejoin that network — and clears it when you
leave, so a LAN proxy can't strand you on mobile data.

**One binding can answer to several Wi-Fi names.** A dual-band router is one
network to its owner and two names to Android — "Home" and "Home-5G" —
so a binding holds a list of names and covers both. Binding on a name DevTile
doesn't know yet, on a gateway it does, prompts:

> "Home" is on the same gateway as "Home-5G". Add this name to that
> binding instead of creating a second one?

It asks rather than merging silently, because two different routers really can
both use `192.168.1.1`. Existing duplicates can be folded together with "Merge
into another network…", which unions the names and the addresses.

**The other band is adopted without being asked**, because the watcher runs with
no UI and cannot put up a dialog — it would otherwise just clear the proxy and
wait for you to open the app. When a name is unknown but exactly one enabled
binding sits on this gateway, that binding is used *provisionally*, and the name
is written onto it only once one of its proxies has actually answered:

```
bound only on ssids=['Home'], then joined the 5GHz band:
Home-5G: proxy set to 192.168.1.200:8888 (skipped 1)
  — learned Home-5G is the same router
```

That proof is what makes it safe. A café reusing `192.168.1.1` has no home proxy
answering, so nothing is applied and no alias is recorded — the guess costs
nothing and only a confirmed one is remembered. Bind once on either band and both
work from then on.

**Each network has its own switch**, so a network can be remembered but dormant —
the office proxy stays on file while you're at home instead of being deleted and
retyped on Monday. Switching one off drops the proxy immediately if that's the
network you're on:

```
Home-5G is switched off for proxying — cleared 192.168.1.200:8888
```

A switched-off row is invisible to the automation, which also means it can't make
an otherwise unambiguous situation ambiguous.

**Up to five addresses per network, and the reachable one wins.** The machine
running the proxy moves: a laptop answers on one address while it's on the 2.4GHz
band and a different one on 5GHz, even though the phone never left its own
network. Rather than making that the user's problem, a binding holds a candidate
list and the address that actually answers is chosen at apply time. Tap a network
in "Saved bindings" to expand it and edit or delete individual addresses.

**Verified before it's applied**, and with several candidates that verification
*is* the selection mechanism — which is why it isn't optional. It's deliberately
not just a TCP connect, which would pass an SSH daemon just as happily: after
connecting, DevTile sends a `CONNECT` and requires a well-formed HTTP status line
back. A real proxy answers 200, or 403/405/407 if it dislikes the target or wants
auth — all of which prove it's an HTTP proxy.

```
192.168.1.200:8888: answered in 489ms (HTTP/1.1 200 Connection established)
```

The address already in place is tried first, so a working setup isn't churned
just because another candidate sits earlier in the list. If nothing answers, no
proxy is applied and every failure is reported — committing an unreachable proxy
is how a device loses all connectivity with nothing pointing at why.

**When the new network's proxy is down, you end up with no proxy — not the old
one.** Moving from a network whose proxy worked to one whose proxy doesn't:

```
Not on Wi-Fi — cleared 192.168.1.200:8888
192.168.1.32:8888: connection refused — not applied — no proxy set
proxy watcher retrying in 5000ms
```

The previous proxy is dropped because it belongs to a network you've left, and
the new one is refused because it isn't answering. That leaves a direct
connection, which is the only option here that still has working internet.
Because "not up yet" is the common cause — you joined the network before starting
Charles — the watcher then retries on a bounded backoff of 5s, 15s and 45s before
giving up until something actually changes.

**It only clears its own work.** The watcher clears a proxy when you leave a
bound network, but only if DevTile is the one that set it. A proxy you set by
hand is left alone and reported as such. Automation that silently undoes your
manual work is worse than automation that does nothing.

### Identifying the network

The SSID is the obvious key and the least available one. What it actually needs:

- `ACCESS_FINE_LOCATION` **and** `ACCESS_COARSE_LOCATION` — since Android 12 the
  platform treats fine-without-coarse as ungranted and the name stays hidden.
- Location services switched on.
- The app in the **foreground**. The app op is granted `foreground` only, so a
  background job gets nothing regardless of what was agreed to.

Two traps worth knowing if you touch this code. `getNetworkCapabilities()` hands
back a *redacted* `WifiInfo` — the literal string `<unknown ssid>`, not null — so
chaining fallbacks on nullity alone silently stops at a placeholder. And even
fully granted, the background job still can't see the name.

So the SSID is treated as a label, and the durable identity is the **default
gateway** from `LinkProperties`, which is not location-sensitive: it works with
location denied outright and keeps working in the background job. A gateway
isn't globally unique — every other router is `192.168.1.1` — but it doesn't
need to be. Bindings store both identifiers whenever both are visible, and a
match on either wins:

```
192.168.1.200:8888  ←  Home · 192.168.1.1
```

**The SSID wins whenever it's readable.** A dual-band router advertises two
names over one gateway — "Home" and "Home-5G" — and those are two
different networks to the person using them, worth different proxies. So the
gateway is strictly a *fallback* for when the name is withheld, never a second
way to match: treating it as one makes "Home-5G" match a binding made for
"Home", which is wrong.

That means location permission is **optional but not free**. Without it you get
`Wi-Fi at 192.168.1.1` instead of names, and two bands on one router become
indistinguishable. When several bindings share a gateway and the name is hidden,
the watcher reports the ambiguity and changes nothing rather than applying a coin
flip.

Bindings are made for the network you're currently on: enter the proxy and tap
Bind.

### What it costs you

- **A foreground service, and a notification with it.** It runs only while
  auto-apply is on; switch that off and both go away. Measured behaviour:

  ```
  wifi off  ->  cleared 192.168.1.200:8888          within ~3s
  wifi on   ->  Home-5G: set 192.168.1.200:8888 within ~5s
  ```

  JobScheduler was tried first and **cannot** do this. A self-re-arming 30s job
  got batched into a **~12 hour window** even with the app in standby bucket
  ACTIVE and zero unmet constraints, and the periodic APIs floor at 15 minutes.
  Forcing the same job by hand ran it correctly and instantly, which isolated the
  fault to scheduling rather than logic. Only
  `registerDefaultNetworkCallback` reacts promptly in both directions, and it
  needs a live process.

  Despite the notification this is the *cheaper* design: no wakelock, no timer,
  no polling, zero CPU between network changes. The notification-free
  alternative was a ~90s alarm poll, which would wake the CPU out of idle about a
  thousand times a day to conclude nothing had changed.
The proxy screen does redraw itself while open. It registers a `ContentObserver`
on the proxy keys and a default-network callback for the visible lifetime only,
so a change made by the background job, the tile, adb or Settings shows up
without touching the screen. Bursts are coalesced on a 250ms handler, because a
single Wi-Fi join fires several capabilities callbacks.

### Careful

Uninstalling DevTile while a proxy is set leaves that proxy on the device with
nothing left to clear it — the same trap upstream warns about. Clear the proxy
before uninstalling, or afterwards from a shell:

```bash
adb shell settings put global http_proxy :0
adb shell settings put global global_http_proxy_port 0
```

## Why the first tile tap feels slow

Measured on a Pixel 10 Pro (Android 17), `cmd statusbar click-tile` on a cold
process:

```
14:22:29.618  click-tile received
14:22:32.512  Start proc ... for bound-service {DevOptionsTileService}   <- +2.9s
```

The ~3s is spent before the app process even starts, and it is *not* the settings
write — the provider write itself measures ~80ms warm. SystemUI has to bind the
`TileService`, and binding cold-starts the process. Opening the QS panel is what
kicks the bind off, so tapping a tile within ~3s of pulling the panel down means
your tap waits on it. Once the process is warm, repeated taps are instant and no
`Start proc` appears at all.

None of that is reachable from app code. What the app does control is everything
after `onClick` arrives, so `SecureSettingTileService.onClick` repaints the tile
optimistically *before* writing, rather than after two provider round-trips. If
you want to avoid the wait entirely, use the in-app switches or leave the QS
panel open for a beat before tapping.

## Things that will bite you

- **The permission grant outlives the ADB session.** Turning USB debugging off
  from the tile kills your adb connection, but the grant stays, so the tile can
  turn it back on. Don't uninstall/reinstall while debugging is off — a reinstall
  drops the grant and you'd need another way in.
- **`adb_enabled` is the wire-level switch.** Setting it to 1 doesn't authorize
  any host; your machine's RSA key still has to be accepted, and revoking
  authorizations is separate.
- **OEM skins vary.** MIUI/HyperOS, ColorOS and One UI sometimes gate
  `pm grant` for secure settings, keep a second "USB debugging (security
  settings)" flag, or re-hide developer options on reboot. If a write silently
  doesn't stick, that's usually why.
- **Work profiles / managed devices.** A DPC can lock these settings; writes
  throw or no-op.
- **API 34 deprecation.** `startActivityAndCollapse(Intent)` was replaced by the
  `PendingIntent` overload; both paths are handled in
  `SecureSettingTileService`.
- Tiles here are passive (`ACTIVE_TILE=false`), so state refreshes in
  `onStartListening`. While listening they also register a `ContentObserver` on
  their keys, so a flag changed from Settings, the in-app switches or adb is
  reflected without closing the panel.
