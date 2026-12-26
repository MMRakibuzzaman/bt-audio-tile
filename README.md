# BT Audio Tile

Lightweight root-dependent Android app (packaged as a privileged **KernelSU Next / Magisk / APatch** module) that adds a Quick Settings tile (**BT Audio**) opening a blurred, power-menu style floating overlay for Developer Options Bluetooth Audio controls.

## Releases
Download both files from the **Releases** page (published automatically by GitHub Actions — no standalone APK is uploaded):
- **`BtAudioTile-Magisk.zip`** — Privileged system module (mounts **BT Audio Tile** in `/system/priv-app` with `BLUETOOTH_PRIVILEGED`).
- **`Game_Mode_BT_Audio.prf.xml`** — Optional Tasker automation profile for games.

## Install the Module (`BtAudioTile-Magisk.zip`)
1. Uninstall any previous standalone APK version if present.
2. Flash `BtAudioTile-Magisk.zip` in **KernelSU Next / Magisk / APatch** (compatible with Hybrid Mount / overlayfs / Magic Mount) and reboot.
3. In **KernelSU Next → Superuser**, enable **Show system apps**, find **BT Audio Tile**, and toggle **Superuser ON**.
4. Opening the tile inside a game renders a true `TYPE_APPLICATION_OVERLAY` floating panel (`FLAG_NOT_FOCUSABLE`) and collapses Quick Settings via `cmd statusbar collapse`—so fullscreen games stay active in the background without pausing.

## Optional: Tasker Game Mode Profile (`Game_Mode_BT_Audio.prf.xml`)
Bundled at `tasker/Game_Mode_BT_Audio.prf.xml` and attached to every GitHub Release:
- **Entry (`Game Mode On`)**: Pauses active media, switches A2DP to **SBC Stereo** via `ACTION_SET_SBC`, restarts ViPER4Android if needed, resumes media, and runs a **60-second silence watchdog** (polls active `A2dpStateMachine` `mIsPlaying: false`, auto-kicks A2DP awake after ~2s of silence, and exits early if you leave the game).
- **Exit (`Game Mode Off + BT Reset`)**: Ignores Google Play sign-in / permission popups, stops the watchdog, restores HD audio / disables mono, cycles Bluetooth to clear `AUDIO_STATE_STANDBY`, restarts `com.llsl.viper4android/.service.ViperService`, and resumes media.

### Importing into Tasker
1. Download `Game_Mode_BT_Audio.prf.xml` from the Releases page.
2. In **Tasker**, tap **Profiles** → **Import Profile** and select `Game_Mode_BT_Audio.prf.xml`.
3. Grant Tasker root access (**Use Root** and **Use Global Namespace** are already enabled on both tasks).
4. Edit the profile's **Application** context (and the package names inside both shell scripts) if you play different games than Silver Palace / Wuthering Waves.
