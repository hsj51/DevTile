# DevTile setup

Installs DevTile and grants it `WRITE_SECURE_SETTINGS` — the permission it needs
to write developer flags and the device proxy, and the one no app is allowed to
prompt you for.

## Use it

Connect the phone over USB with **USB debugging** on, then from this folder:

```bash
./setup.sh          # macOS / Linux
```
```bat
setup.cmd           :: Windows
```

The APK sits next to the script, so there is nothing to point it at.

| Flag | Does |
| --- | --- |
| `--grant-only` | Skips the install and just re-grants the permission |
| `--location` | Also grants location, which only affects whether the proxy feature can show Wi-Fi *names* — matching works without it |

## Needs

`adb` on your PATH:

- macOS `brew install --cask android-platform-tools`
- Linux `sudo apt install android-tools-adb`
- Windows [platform-tools](https://developer.android.com/tools/releases/platform-tools)

More than one device attached? Pick one with `ANDROID_SERIAL=<serial> ./setup.sh`.

## If it fails

**"not authorised"** — unlock the phone and accept the *Allow USB debugging*
prompt, then run it again.

**"signatures do not match"** — an older DevTile was signed with a different key.
Uninstalling clears that, but it also drops the permission grant and every saved
network, so it is worth being sure:

```bash
adb uninstall dev.hrutvik.devtile && ./setup.sh
```

**The grant is refused** — some OEM builds (MIUI/HyperOS, ColorOS, One UI) gate
`pm grant` for secure settings. The app's own setup screen carries the root
alternative.

## Worth knowing

The grant survives reboots and app updates, but **not an uninstall**. Turning
USB debugging off from DevTile drops your adb session — the grant persists, which
is exactly what lets the tile turn it back on.
