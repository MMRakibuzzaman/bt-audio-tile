# BT Audio Tile

Lightweight root-dependent Android app that adds a Quick Settings tile (**BT Audio**) opening a blurred, power-menu style floating overlay for Developer Options Bluetooth Audio controls.

## Recommended: Flash the Magisk / KernelSU Module (`BtAudioTile-Magisk.zip`)
1. Open the **Actions** tab on GitHub and run **Build Debug APK** (or push to `main`).
2. Download the **`-magisk-module`** artifact (`BtAudioTile-Magisk.zip`).
3. Uninstall any previous standalone APK version, flash `BtAudioTile-Magisk.zip` in **Magisk / KernelSU / APatch** (works with Hybrid Mount / overlayfs / Magic Mount), and reboot.
4. Installing in `/system/priv-app/BtAudioTile/` grants `BLUETOOTH_PRIVILEGED` directly at boot—eliminating `RootService` IPC hangs completely, while still using one-shot `su` for `setprop`, `master_mono`, and `cmd bluetooth_manager`.

## Alternative: Standalone APK (`app-debug.apk`)
1. Download the `app-debug.apk` artifact and install it.
2. Open **BT Audio Tile** once and approve the superuser prompt (uses `libsu` `RootService` fallback).
