# Clean TV

An Android phone app to **discover, clean, boost, and customize Android TV / Google TV / Fire TV** over the same Wi-Fi using pure ADB over TCP/IP — no PC, no root, and no extra server required on the TV.

## Features

- **Same Wi-Fi TV Auto-Scanner**: Quickly scans your local Wi-Fi network for Android TV / Google TV / Fire TV devices with Network/USB Debugging enabled (port `5555`). Also supports manual IP connect and saves recent TVs.
- **TV Cleaner & RAM Booster**:
  - Live RAM & Storage usage fetched directly from the TV.
  - One-tap **Clean TV Now**: trims app caches (`pm trim-caches`), force-stops background third-party apps (`am force-stop`), and kills idle processes (`am kill-all`).
  - Individual TV app list with **Stop** and **Clear Data** actions.
- **Home Screen / Launcher Switcher**:
  - View all installed Home launchers on your TV and see which one is active.
  - Switch the default TV Home Screen with one tap (`cmd package set-home-activity`).
  - Safely disable ad-heavy stock launchers (enabled only when another launcher is already installed).
  - Recommended clean launchers (**FLauncher**, **Projectivy Launcher**, **ATV Launcher**) with one-tap Play Store launch on the TV.
- **Quick TV Controls**: Home button, Settings shortcut, and Restart TV.

## How to Use (Setup Guide)

1. Install **Clean TV** APK on your Android phone (from the [Releases](../../releases) page).
2. Connect both your **phone** and **TV** to the **same Wi-Fi** network.
3. On your TV:
   - Go to **Settings → Device Preferences → About**.
   - Tap **Build** 7 times to unlock **Developer Options**.
   - Open **Developer Options** and turn ON **USB Debugging** / **Network Debugging** (on Fire TV: **ADB Debugging**).
4. Open **Clean TV** on your phone:
   - Tap **Scan Same Wi-Fi for TVs** (or enter your TV's IP manually).
   - Tap **Connect** and press **Always allow** on the popup that appears on your TV screen.
5. Use the **Clean TV** tab to boost RAM & clear cache, and the **Home Screen** tab to switch launchers!

## Build From Source

```bash
./gradlew assembleRelease
```

The signed APK is generated at:
`app/build/outputs/apk/release/app-release.apk`
