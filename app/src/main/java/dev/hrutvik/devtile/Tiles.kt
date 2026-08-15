package dev.hrutvik.devtile

import android.os.Build

/** Toggles Developer options only. */
class DevOptionsTileService : SecureSettingTileService() {
    override val keys = SecureSettings.DEV_OPTIONS_ONLY
    override val tileLabel = "Developer options"
}

/**
 * Toggles USB debugging. Turning it ON also turns Developer options on, because
 * ADB_ENABLED without DEVELOPMENT_SETTINGS_ENABLED is a state the Settings UI
 * doesn't expect and some OEM skins quietly revert.
 *
 * Turning it OFF drops any live adb session immediately — including the shell
 * you used to grant the permission. That's fine; the grant persists.
 */
class UsbDebuggingTileService : SecureSettingTileService() {
    override val keys = SecureSettings.ADB_WITH_DEV_OPTIONS
    override val disableKeys = SecureSettings.ADB_ONLY
    override val tileLabel = "USB debugging"

    // Reflect ADB state only, so the tile doesn't read as "on" just because
    // developer options happen to be enabled.
    override fun isOn(): Boolean = isSet(ADB)
}

/**
 * Toggles wireless debugging — adb over Wi-Fi — by writing `adb_wifi_enabled`,
 * the same key the Settings toggle uses. Android 11 and up only.
 *
 * Like the USB tile this also turns Developer options on, since the wireless
 * debugging screen lives under it. Enabling the daemon is all this does: your
 * host still has to be paired, and pairing codes are only obtainable from the
 * Settings screen, so first-time setup still goes through there.
 */
class WirelessDebuggingTileService : SecureSettingTileService() {
    override val keys = SecureSettings.ADB_WIFI_WITH_DEV_OPTIONS
    override val disableKeys = SecureSettings.ADB_WIFI_ONLY
    override val tileLabel = "Wireless debugging"

    override val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    override val unsupportedReason: String get() = "Needs Android 11"

    // Reflect the wireless flag only, not developer options.
    override fun isOn(): Boolean = isSet(SecureSettings.ADB_WIFI)
}

/**
 * One tile that flips the whole lot: developer options, USB debugging and
 * wireless debugging together.
 *
 * Unlike the individual debugging tiles this *does* take Developer options down
 * with it — "dev mode off" meaning "everything off" is the entire point of the
 * tile, and someone reaching for it wants one tap, not a tidy-up afterwards.
 *
 * Below Android 11 there is no wireless flag to write, so the set shrinks rather
 * than writing a key nothing reads — which would also leave [isOn] permanently
 * false and the tile stuck reading "off".
 */
class DevModeTileService : SecureSettingTileService() {
    override val keys: List<String>
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            SecureSettings.EVERYTHING
        } else {
            SecureSettings.BOTH
        }

    override val tileLabel = "Dev mode"
}
