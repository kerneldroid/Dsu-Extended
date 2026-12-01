#!/bin/sh

# Optionally unmount public SD card volumes to avoid gsid SELinux allocation failures.
umount_sd=%UNMOUNT_SD
SDCARDS=""
if [ "$umount_sd" = "true" ]; then
  SDCARDS=$(sm list-volumes | grep -v null | grep public | awk '{print $1}')
  if [ -z "$SDCARDS" ]; then
    echo "Unmount SD card is enabled, but no public SD card volume was detected; skipping."
    umount_sd=false
  else
    echo "Unmount SD card is enabled; temporarily unmounting public SD card volume(s)..."
    for vol in $SDCARDS; do
      sm unmount "$vol"
    done
  fi
fi

# Enable Android Dynamic System Updates feature flag.
setprop persist.sys.fflag.override.settings_dynamic_system true

# Launch Android DSU VerificationActivity.
%ACTION_INSTALL

echo "DSU installation prompt started."

if [ "$umount_sd" = "true" ] && [ -n "$SDCARDS" ]; then
  echo "Remounting SD card volume(s) in 60 seconds..."
  (
    sleep 60
    for vol in $SDCARDS; do
      sm mount "$vol"
    done
  ) >/dev/null 2>&1 &
fi
