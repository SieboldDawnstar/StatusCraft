<img width="1376" height="768" alt="statuscraft-xda-hero-banner" src="https://github.com/user-attachments/assets/8faf4a99-b091-4291-bc03-0fd2a5ea89d0" />

# StatusCraft Studio

**StatusCraft Studio** is a native Android (Jetpack Compose + 120Hz Canvas) status bar, Quick Settings header, Dynamic Island, and Live Pill customization suite for Samsung One UI and Android 13–17 devices—with **no root required** (powered by Shizuku, Accessibility, and Notification Listener).

## Highlights

- **5 Original Built-In Vector Icon Packs**: **Velo**, **Plush**, **Halo**, **Slate**, and **Pulse** — covering cellular signal bars, Wi-Fi icons, dynamic battery styles, 10 system status icons, and status bar emblems, alongside One UI 9 native styles and custom SVG pack importing.
- **120Hz Live Status Bar & Dual Status Bar**: Customizable clock position/fonts/colors, signal & Wi-Fi fine-tuning, 16 battery styles with charging animations, thermal temperature & charging wattage telemetry, live network traffic speed, live weather badge, and standalone top/bottom battery bar.
- **Dynamic Island & Live Pill**: Hybrid heads-up cutout alerts and Full Dynamic Island mode with inline Quick Reply, live sports scoreboards, floating One UI 9 media player, and camera-cutout-aware pill shrinking.
- **Quick Settings & Automation**: Custom Quick Settings header banners & clocks, per-app forced contrast & overlay exclusion lists, Quick Tap status bar gestures, auto-switching Day/Night presets, and Samsung Modes & Routines / Tasker integration.
- **Easy Sharing & Backups**: `.statuscraft.json` file sharing and compact `SC1:` share codes with calibration-safe import preview.

## Project Structure

- `statuscraft/` — Complete Gradle Android application (`dev.statuscraft.oneui9`, minSdk 33 / Android 13, targetSdk 37).
- `.github/workflows/build-apk.yml` — Automated GitHub Actions release APK build workflow.

## Building the APK

### Option A: GitHub Actions (Recommended, No PC Needed)
1. Fork or clone this repository.
2. *(Optional for permanent update signatures)* Add `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD` under **Settings → Secrets and variables → Actions**.
3. Push to `main` or trigger **Build StatusCraft Android APK** in the **Actions** tab to download the release-signed `StatusCraft-Studio-v1.1.x-release-apk` artifact.

### Option B: Local Build (Android Studio / Android Code Studio)
1. Open the **`statuscraft/`** directory in Android Studio (JDK 17, Android SDK 37) or Android Code Studio / AndroidIDE.
2. *(Optional release signing)* Run `sh generate_keystore.sh` inside `statuscraft/` once to create a local `release.keystore` and `keystore.properties` (both are gitignored).
3. Build with `./gradlew assembleRelease` (or `./gradlew assembleDebug`).

## Quick Device Setup (No Root)

1. Install and start **Shizuku** via Wireless Debugging.
2. Open **StatusCraft Studio** and follow the built-in **Setup Health Checklist** to grant **Appear on Top**, **Shizuku Authorization**, **Accessibility Service**, and **Notification Access**.
3. Tap **Apply Blacklist** and **Start Overlay**, then fine-tune cutout/vertical alignment if needed.

## License

StatusCraft Studio is licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see the [LICENSE](LICENSE) file for full details.
