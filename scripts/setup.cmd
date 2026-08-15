@echo off
setlocal EnableDelayedExpansion
rem
rem DevTile setup - installs the APK sitting next to this script and grants the
rem permission the app cannot ask for itself.
rem
rem   setup.cmd                install + grant
rem   setup.cmd --grant-only   skip the install, just (re)grant
rem   setup.cmd --location     also grant location, for per-Wi-Fi proxy names
rem

set "PACKAGE=dev.hrutvik.devtile"
set "PERMISSION=android.permission.WRITE_SECURE_SETTINGS"
set "GRANT_ONLY=0"
set "WITH_LOCATION=0"

:parse
if "%~1"=="" goto parsed
if /I "%~1"=="--grant-only" set "GRANT_ONLY=1"
if /I "%~1"=="--location"   set "WITH_LOCATION=1"
shift
goto parse
:parsed

echo.
echo DevTile setup
echo.

rem ---- adb -------------------------------------------------------------
where adb >nul 2>&1
if errorlevel 1 (
  echo   adb not found. Install Android platform-tools and add it to PATH:
  echo     https://developer.android.com/tools/releases/platform-tools
  exit /b 1
)

rem ---- device ----------------------------------------------------------
adb start-server >nul 2>&1
set "SERIAL="
set "COUNT=0"
for /f "skip=1 tokens=1,2" %%a in ('adb devices') do (
  if "%%b"=="device" (
    set /a COUNT+=1
    if not defined SERIAL set "SERIAL=%%a"
  )
  if "%%b"=="unauthorized" (
    echo   Device %%a is connected but not authorised.
    echo   Unlock the phone, accept the "Allow USB debugging" prompt, re-run.
    exit /b 1
  )
)

if "%COUNT%"=="0" (
  echo   No device. Connect the phone over USB with USB debugging enabled,
  echo   or pair it with "adb connect ^<ip^>:^<port^>" first.
  exit /b 1
)
if %COUNT% GTR 1 (
  echo   More than one device is attached. Pick one:
  adb devices
  echo   set ANDROID_SERIAL=^<serial^> ^&^& setup.cmd
  exit /b 1
)
if defined ANDROID_SERIAL set "SERIAL=%ANDROID_SERIAL%"

for /f "delims=" %%m in ('adb -s %SERIAL% shell getprop ro.product.model 2^>nul') do set "MODEL=%%m"
for /f "delims=" %%v in ('adb -s %SERIAL% shell getprop ro.build.version.release 2^>nul') do set "RELEASE=%%v"
echo   Device: %MODEL% (Android %RELEASE%^) - %SERIAL%

rem ---- install ---------------------------------------------------------
if "%GRANT_ONLY%"=="0" (
  set "APK="
  rem Prefer an APK beside the script, then one in the working directory.
  for %%f in ("%~dp0*.apk") do if not defined APK set "APK=%%f"
  if not defined APK for %%f in ("%CD%\*.apk") do if not defined APK set "APK=%%f"

  if not defined APK (
    echo   No .apk found next to this script or in %CD%.
    echo   Download DevTile.apk into this folder, or run with --grant-only.
    exit /b 1
  )

  echo   Installing !APK!
  adb -s %SERIAL% install -r "!APK!" > "%TEMP%\devtile_install.txt" 2>&1
  if errorlevel 1 (
    findstr /C:"INSTALL_FAILED_UPDATE_INCOMPATIBLE" /C:"signatures do not match" "%TEMP%\devtile_install.txt" >nul
    if not errorlevel 1 (
      echo   An existing DevTile is signed with a different key, so this build
      echo   can't update it. Uninstalling first will drop the permission grant
      echo   and any saved networks:
      echo       adb -s %SERIAL% uninstall %PACKAGE%
      exit /b 1
    )
    type "%TEMP%\devtile_install.txt"
    echo   Install failed.
    exit /b 1
  )
  echo   Installed
)

rem ---- the permission it can't ask for itself --------------------------
adb -s %SERIAL% shell pm grant %PACKAGE% %PERMISSION% >nul 2>&1

adb -s %SERIAL% shell dumpsys package %PACKAGE% 2>nul | findstr /C:"%PERMISSION%: granted=true" >nul
if errorlevel 1 (
  echo   Could not grant %PERMISSION%.
  echo   Some OEM builds ^(MIUI/HyperOS, ColorOS, One UI^) gate pm grant for
  echo   secure settings. Check the app's setup screen for the root alternative.
  exit /b 1
)
echo   WRITE_SECURE_SETTINGS granted

rem ---- optional: Wi-Fi names for the proxy feature ----------------------
if "%WITH_LOCATION%"=="1" (
  adb -s %SERIAL% shell pm grant %PACKAGE% android.permission.ACCESS_FINE_LOCATION >nul 2>&1
  adb -s %SERIAL% shell pm grant %PACKAGE% android.permission.ACCESS_COARSE_LOCATION >nul 2>&1
  echo   Location granted - needed only to show Wi-Fi names; matching works without it
)

echo.
echo   Done. Open DevTile, or add its tiles from Quick Settings.
echo.
endlocal
