#!/bin/bash
# Runs inside the emulator job: photographs the built-in map with and without internet.
set -x
P=com.splitscreenx.auto
OUT=probe; mkdir -p $OUT
adb root; sleep 5; adb wait-for-device
adb install -r -g "$(ls vela/app/build/outputs/apk/debug/*.apk | grep -E 'x86_64|universal|debug' | head -1)"
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
adb shell settings put secure location_mode 3
fix() { adb emu geo fix 101.6869 3.1390; }   # Kuala Lumpur, a public place
shot() { adb exec-out screencap -p > "$OUT/$1.png"; }
run() {
  adb shell am force-stop $P
  adb logcat -c
  fix
  adb shell am start -W -n $P/com.splitscreenx.auto.PreviewActivity
  for t in 1 2 3 4 5 6; do fix; sleep 10; [ $t = 2 ] && shot "$1-20s"; done
  shot "$1-60s"
  adb logcat -d -v time > "$OUT/$1.log"
}
adb shell pm list packages | grep -i vela
adb shell cmd connectivity airplane-mode enable; sleep 5
run offline-empty
adb shell cmd connectivity airplane-mode disable; sleep 25
adb shell ping -c 1 -W 5 tiles.openfreemap.org
run online
adb shell cmd connectivity airplane-mode enable; sleep 5
run offline-cached
adb shell cmd connectivity airplane-mode disable
grep -hE 'VelaCar|VelaLocalTiles|Mbgl|SplitScreenX|SplitX|AndroidRuntime' $OUT/online.log | tail -60
exit 0
