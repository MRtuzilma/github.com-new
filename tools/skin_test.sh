#!/bin/bash
# Emulyatorda: ilovani o'rnatadi, har bir ko'rinishga o'tadi, xato bo'lsa logcat'ni yig'adi.
set -x
APK=$1
OUT=out; mkdir -p $OUT
PKG=uz.avtolauncher
adb install -r -g "$APK" || adb install -r "$APK"
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION RECORD_AUDIO POST_NOTIFICATIONS BLUETOOTH_CONNECT READ_MEDIA_VIDEO READ_MEDIA_AUDIO; do
  adb shell pm grant $PKG android.permission.$p 2>/dev/null || true
done
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow || true
cat > /tmp/dash.xml <<X
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="setup_done" value="true" />
    <int name="skin" value="1" />
</map>
X
adb push /tmp/dash.xml /data/local/tmp/dash.xml
adb shell am start -n $PKG/.MainActivity
sleep 8
adb shell am force-stop $PKG
adb shell run-as $PKG sh -c 'mkdir -p shared_prefs; cat /data/local/tmp/dash.xml > shared_prefs/dash.xml'
adb logcat -c
adb shell am start -n $PKG/.MainActivity
sleep 25
adb shell input keyevent 4 || true
sleep 2
adb exec-out screencap -p > $OUT/00_start.png
for i in $(seq 1 11); do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  XY=$(python3 - <<'P'
import re
s=open('/tmp/ui.xml',encoding='utf-8',errors='ignore').read()
m=re.search(r'content-desc="Ko\'rinishni almashtirish"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',s)
if not m:
    m=re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*content-desc="Ko\'rinishni almashtirish"',s)
print("" if not m else f"{(int(m[1])+int(m[3]))//2} {(int(m[2])+int(m[4]))//2}")
P
)
  echo "qadam $i tugma: $XY"
  if [ -z "$XY" ]; then cp /tmp/ui.xml $OUT/ui_$i.xml; adb exec-out screencap -p > $OUT/missing_$i.png; adb shell am start -n $PKG/.MainActivity; sleep 10; continue; fi
  adb shell input tap $XY
  sleep 9
  adb exec-out screencap -p > $OUT/skin_$i.png
  adb shell run-as $PKG cat shared_prefs/dash.xml | grep '"skin"' || true
  if ! adb shell pidof $PKG >/dev/null; then echo "ILOVA YOPILDI qadam $i"; fi
done
adb logcat -d > $OUT/logcat.txt
grep -n -A40 "FATAL EXCEPTION" $OUT/logcat.txt | head -200 > $OUT/crash.txt || true
grep -n "AndroidRuntime\|libc  \|DEBUG   :" $OUT/logcat.txt | head -80 >> $OUT/crash.txt || true
adb shell run-as $PKG ls files 2>/dev/null
adb shell run-as $PKG sh -c 'cat files/diag*.txt 2>/dev/null | tail -80' > $OUT/diag.txt || true
echo "=== CRASH ==="; cat $OUT/crash.txt | head -120
