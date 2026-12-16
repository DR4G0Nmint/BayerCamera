#!/bin/sh
# Turn the camera HAL image dump on or off on a rooted Galaxy A26 5G.
#
#   tools/enable-hal-dump.sh on  [serial] [video-number]
#   tools/enable-hal-dump.sh off [serial]
#   tools/enable-hal-dump.sh oneshot [serial] [video-number] [seconds] [count]
#
# "on" patches camera.s5e8835.so, bind-mounts it over the vendor copy, sets the
# dump properties, restarts the camera provider and opens the camera app.
# Frames land in /data/vendor/camera/ as *.raw plus *.rawmeta.
#
# "oneshot" does "on", waits, then does "off" and restarts the provider. Use it
# for a quick check: it leaves the phone in its normal state.
#
# The dump state must not stay on in normal use. It makes the camera fail in
# normal apps. "off" removes the mount, clears the properties and restarts the
# provider. The bind mount is also lost on reboot, but the persist properties
# stay, so run "off" after a reboot too.
set -e
cd "$(dirname "$0")/.."

ACTION="${1:-on}"
SERIAL="${2:-}"
VIDEO="${3:-101}"
SECONDS_TO_WAIT="${4:-8}"
COUNT="${5:-1}"
LIB="a26_cam_hal/camera.s5e8835.so"
PATCHED="/data/local/tmp/camera_patched.so"
TARGET="/vendor/lib64/hw/camera.s5e8835.so"
PROVIDER="vendor.samsung.hardware.camera.provider-service_64"

ADB="adb"
[ -n "$SERIAL" ] && ADB="adb -s $SERIAL"

root() {
    $ADB shell "su 0 sh -c '$1'"
}

do_on() {
    [ -f "$LIB" ] || { echo "missing $LIB" >&2; exit 1; }
    python3 tools/patch-hal-dump.py "$LIB" /tmp/camera_patched.so
    $ADB push /tmp/camera_patched.so "$PATCHED" >/dev/null
    root "chmod 644 $PATCHED; chcon u:object_r:vendor_file:s0 $PATCHED; \
        mount --bind $PATCHED $TARGET"
    root "setprop persist.vendor.hal.camera.debug.enable 1; \
        setprop persist.vendor.hal.camera.debug.dump.image.mode 1; \
        setprop persist.vendor.hal.camera.debug.dump.image.startFrameNumber 1; \
        setprop persist.vendor.hal.camera.debug.dump.image.totalCount $COUNT; \
        setprop persist.vendor.hal.camera.debug.dump.image.fimcVideoNum.preview $VIDEO; \
        setprop persist.vendor.hal.camera.debug.dump.image.fimcVideoNum.reprocess $VIDEO"
    for p in $(root "pidof $PROVIDER" | tr -d '\r'); do
        root "kill -9 $p" || true
    done
    sleep 2
    $ADB shell "am force-stop com.sec.android.app.camera"
    $ADB shell "am start -a android.media.action.STILL_IMAGE_CAMERA" >/dev/null
}

do_off() {
    $ADB shell "am force-stop com.sec.android.app.camera" || true
    for p in $(root "pidof $PROVIDER" | tr -d '\r'); do
        root "kill -9 $p" || true
    done
    sleep 1
    root "umount -l $TARGET 2>/dev/null; umount -l $TARGET 2>/dev/null; \
        rm -f $PATCHED; \
        setprop persist.vendor.hal.camera.debug.enable 0; \
        setprop persist.vendor.hal.camera.debug.dump.image.mode 0; \
        setprop persist.vendor.hal.camera.debug.dump.image.startFrameNumber 0; \
        setprop persist.vendor.hal.camera.debug.dump.image.totalCount 0; \
        setprop persist.vendor.hal.camera.debug.dump.image.fimcVideoNum.preview 0; \
        setprop persist.vendor.hal.camera.debug.dump.image.fimcVideoNum.reprocess 0; \
        setprop vendor.hal.camera.debug.enable 0; \
        setprop vendor.hal.camera.debug.dump.image.mode 0"
    sleep 1
    echo "mount left: $(root "mount | grep -c camera.s5e8835" | tr -d '\r')"
    echo "dump enable: $(root "getprop persist.vendor.hal.camera.debug.enable" | tr -d '\r')"
    echo "Dump off, mount removed, provider restarted."
}

case "$ACTION" in
on)
    do_on
    echo "Camera opened. Frames land in /data/vendor/camera/."
    echo "Run '$0 off $SERIAL' after the test to restore normal camera use."
    ;;
off)
    do_off
    ;;
oneshot)
    do_on
    sleep "$SECONDS_TO_WAIT"
    root "ls -lS /data/vendor/camera/ | head -6"
    do_off
    ;;
*)
    echo "usage: $0 on|off|oneshot [serial] [video-number] [seconds] [count]" >&2
    exit 2
    ;;
esac
