# BT Audio Tile

Lightweight root-dependent Android app that adds a Quick Settings tile (**BT Audio**) opening a blurred, power-menu style floating overlay for Developer Options Bluetooth Audio controls.

## Recommended: Flash the KernelSU Next / Magisk Module (`BtAudioTile-Magisk.zip`)
1. Open the **Actions** tab on GitHub and run **Build Debug APK** (or push to `main`).
2. Download the **`-magisk-module`** artifact (`BtAudioTile-Magisk.zip`).
3. Uninstall any previous standalone APK version, flash `BtAudioTile-Magisk.zip` in **KernelSU Next / Magisk / APatch** (works with Hybrid Mount / overlayfs / Magic Mount), and reboot.
4. In **KernelSU Next → Superuser**, enable **Show system apps**, find **BT Audio Tile**, and toggle **Superuser ON**.
5. Opening the tile inside a game renders a true `TYPE_APPLICATION_OVERLAY` floating panel (`FLAG_NOT_FOCUSABLE`) and collapses Quick Settings via `cmd statusbar collapse`—so fullscreen games stay active in the background without pausing.

## Alternative: Standalone APK (`app-debug.apk`)
1. Download the `app-debug.apk` artifact and install it.
2. Open **BT Audio Tile** once and approve the superuser prompt (uses `libsu` `RootService` fallback).
