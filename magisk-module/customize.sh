ui_print "- Installing BT Audio Tile as a privileged system app"
ui_print "- Path: /system/priv-app/BtAudioTile/BtAudioTile.apk"

# Remove any prior standalone user APK so /system/priv-app signature & permissions take effect cleanly
if command -v pm >/dev/null 2>&1; then
  pm uninstall com.btaudio.quicktile >/dev/null 2>&1 || true
fi

set_perm_recursive "$MODPATH/system" 0 0 0755 0644
set_perm_recursive "$MODPATH/system/priv-app/BtAudioTile" 0 0 0755 0644
