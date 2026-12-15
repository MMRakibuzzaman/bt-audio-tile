# BT Audio Tile

Lightweight root-dependent Android app that adds a Quick Settings tile (**BT Audio**) opening a blurred, power-menu style floating overlay for Developer Options Bluetooth Audio controls.

## Why `RootService` (UID 0)?
Calling `BluetoothA2dp.setCodecConfigPreference` and `setOptionalCodecsEnabled` directly from an app requires `BLUETOOTH_PRIVILEGED`. By running `BtRootService` inside `libsu` as **UID 0 (root)**, privileged Binder calls to `IBluetoothA2dp` succeed on rooted Android 10–15 (Magisk, KernelSU, APatch) without modifying `/system/priv-app`.

## Option A: Build an APK with GitHub Actions (No Android Studio needed)
1. Create a new GitHub repository and upload this unzipped folder.
2. Open the **Actions** tab on GitHub and run **Build Debug APK** (or push to `main`).
3. Download the `app-debug.apk` artifact and install it on your phone.

## Option B: Build locally in Android Studio
1. Open this folder in **Android Studio Ladybug / Meerkat** or newer.
2. Let Gradle sync (downloads `libsu` 6.0.0 and `HiddenApiBypass` 4.3).
3. Click **Build > Build Bundle(s) / APK(s) > Build APK(s)** or run directly over ADB.

## First-Time Setup on Phone
1. Open **BT Audio Tile** once and approve the **Magisk / KernelSU** root prompt.
2. Tap **Add Quick Settings Tile** (Android 13+) or pull down Quick Settings and drag **BT Audio** into your active tiles.
3. Tap **BT Audio** anytime to open the blurred floating overlay.
