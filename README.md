# LFP Launcher v2

A minimal, configurable, performance-first Android home screen launcher for low-RAM devices.

Target device context: moto e(7i) power (2 GB RAM, Android 10 / API 29, armeabi-v7a, no SIM).

## Design goals

- Fast and low memory: no animations, no blur, no widgets, no background services.
- Framework-only Java app (no AndroidX/Material/Compose).
- Your wallpaper stays visible behind the launcher, with an adjustable dim scrim.
- List and Grid layouts, configurable in-app.
- Reversible: install and set as Home app; uninstall or switch back to stock anytime.

## Preview

<img width="360" height="800" alt="image" src="https://github.com/user-attachments/assets/fa0ac4fd-617c-4556-8625-edefa7aa06dd" />

<img width="360" height="800" alt="image" src="https://github.com/user-attachments/assets/d63833de-2bf6-4f18-a739-909bf0d2ab58" />

## Features

- Clock + date header (toggleable), search bar (instant in-memory filter)
- Favorites section (pinned strip in Grid mode, top section in List mode)
- **List mode:** text-first A-Z list with optional small cached icons
- **Grid mode:** icon grid with 3/4/5 columns + horizontal favorites strip (no dark boxes behind icons/labels; the wallpaper shows cleanly)
- **Home mode (default):** wallpaper-only home screen with a small bottom handle — swipe up from the bottom or tap the handle to reveal the app drawer; tap `▾` or press Back to hide it again. Can be switched to "Always show apps" in Settings.
- Long-press an app: Open / Favorite / App info / Uninstall / Hide
- **Settings** (tap `⋮` in the header, or long-press empty space):
  - Home mode: Always show apps / Wallpaper only (swipe up)
  - Layout: List / Grid
  - Wallpaper dim: None / 25% / 50% / 75% (only applies when the app list is visible)
  - Theme: Dark / Pure black (OLED) / Light
  - Icons: Off / On
  - Text size: Small / Medium / Large
  - Grid columns: 3 / 4 / 5
  - Clock and Favorites on/off
  - Hide apps
  - Presets: Wallpaper only, Ultra-minimal, Balanced, Grid home
  - Restore stock launcher instructions

## Build

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Uses the Gradle 8.7 wrapper (AGP 8.5.2) and Android SDK platform 34 + build-tools 34.0.0.
`local.properties` is machine-specific and ignored by git.

## Set as launcher / revert

Install the APK, press Home, and select **LFP Launcher** (or from your PC):

```bash
adb shell cmd package set-home-activity com.lfp.launcher/.MainActivity
```

To revert to stock:

```bash
adb shell cmd package set-home-activity com.android.launcher3
adb uninstall com.lfp.launcher
```
