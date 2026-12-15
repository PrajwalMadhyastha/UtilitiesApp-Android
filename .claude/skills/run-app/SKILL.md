---
name: run-app
description: Build, install and launch the Utilities Android app on the connected device or emulator, then screenshot it to verify a change. Use when asked to run, launch, try or visually check the app, or to confirm a UI change works.
---

# Run the app on a device

1. Pick the device. `adb devices` — if more than one is attached and the user didn't say which, ask. Note the router-scraping WiFi tool only works on the real phone on the home network, not the emulator.
2. Build and install (no system JDK — always set JAVA_HOME):
   ```bash
   JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew installDebug
   ```
   Add `-Pandroid.injected.testOnly=false` only if install fails with a testOnly error. Run long builds in the background.
3. Launch:
   ```bash
   adb shell am start -n com.prajwal.utilities/.ui.MainActivity
   ```
4. Look at it:
   - Screenshot: `adb exec-out screencap -p > "$SCRATCH/screen.png"` (use the session scratchpad), then read the PNG.
   - Structure / tap targets: `android layout` (JSON UI tree) and `android screen`. Read `~/.gemini/config/plugins/android-cli-plugin/skills/references/interact.md` (read-only — it belongs to Antigravity) before driving the device with them.
   - Tap / type: `adb shell input tap X Y`, `adb shell input text '...'`.
5. Logs if something breaks: `adb logcat -d --pid=$(adb shell pidof com.prajwal.utilities) | tail -200`.

## Cautions

- The device holds the owner's **real** wealth, cricket and challan data. Don't uninstall, `pm clear`, or reinstall in a way that wipes app data, and don't add/delete records unless asked. `installDebug` keeps data; uninstalling does not.
- Wealth Tracker is behind biometric unlock — you can't pass it yourself. Ask the user to unlock if you need to see those screens.
- Don't trigger live syncs (RapidAPI challan checks, Karnataka One) unnecessarily — RapidAPI has a quota.
