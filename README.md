# LFP Launcher

A minimal, performance-first Android home screen launcher for low-RAM devices.

Target device context: moto e(7i) power (2 GB RAM, Android 10 / API 29, armeabi-v7a, no SIM).

## Design goals

- Fast and low memory: no animations, no blur, no widgets, no background services.
- Framework-only Java app (no AndroidX/Material/Compose).
- Text-first vertical list with optional small icons.
- Favorites pinned at top, searchable A-Z app list below.
- Reversible: install and set as Home app; uninstall to go back.

## Features (v1)

- Clock + date header
- Search bar (instant in-memory filter)
- Favorites section (long-press to add/remove)
- All apps A-Z list
- Long-press actions: Open, Add/remove favorite, App info, Uninstall
- Tap an app to launch

## Build

This machine does not include a full Android build toolchain. Build on a machine with:
- JDK 17+
- Android SDK (platform 29, build-tools)
- Gradle

Typical:

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Or use an Android build environment / GitHub Actions.

## Set as launcher

Install the APK, press Home, and select **LFP Launcher** as the default Home app.
To revert: Settings -> Apps -> Default apps -> Home app (or uninstall LFP Launcher).
# LFP
