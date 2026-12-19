#!/bin/bash
# Emulyatorda: ilovani o'rnatadi, har bir ko'rinishga o'tadi, xato bo'lsa logcat'ni yig'adi.
APK=$1
OUT=out; mkdir -p $OUT
PKG=uz.avtolauncher
adb install -r -g "$APK" || adb install -r "$APK"
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 0
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION RECORD_AUDIO POST_NOTIFICATIONS READ_MEDIA_VIDEO READ_MEDIA_AUDIO; do
  adb shell pm grant $PKG android.permission.$p 2>/dev/null || true
done
printf '%s\n' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>" '<map>' '<boolean name="setup_done" value="true" />' '<int name="skin" value="1" />' '</map>' > /tmp/dash.xml
adb push /tmp/dash.xml /data/local/tmp/dash.xml
adb shell am start -n $PKG/.MainActivity; sleep 8
adb shell am force-stop $PKG
timeout 20 adb shell "run-as $PKG sh -c 'mkdir -p shared_prefs; cat /data/local/tmp/dash.xml > shared_prefs/dash.xml'"
adb logcat -c
adb shell am start -n $PKG/.MainActivity
sleep 20
# Litsenziya oynasi: "3 kun bepul sinab ko'rish"
for n in 1 2 3; do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  XY=$(python3 -c "
import re
try: s=open('/tmp/ui.xml',encoding='utf-8',errors='ignore').read()
except Exception: s=''
for pat in ['bepul sinab','Sinab','Davom','OK','Ruxsat','Allow','ALLOW']:
    m=re.search(r'text=\"[^\"]*'+pat+r'[^\"]*\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',s)
    if m: print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2); break
")
  echo "bosish: $XY"
  [ -n "$XY" ] && adb shell input tap $XY
  sleep 4
done
adb shell am start -n $PKG/.MainActivity
sleep 12
adb exec-out screencap -p > $OUT/a00_start.png
k=0
for id in 2 5 6 10 11 22 28 1 25 2 1 25; do
  k=$((k+1))
  adb shell am broadcast -a uz.avtolauncher.TEST_SKIN --ei id $id -p $PKG >/dev/null
  sleep 8
  adb exec-out screencap -p > $OUT/s$(printf %02d $k)_$id.png
  if adb shell pidof $PKG >/dev/null; then echo "OK ko'rinish $id"; else echo "ILOVA YOPILDI ko'rinish $id"; adb shell am start -n $PKG/.MainActivity; sleep 15; fi
done
# 25-ko'rinish: harakat (≈40 km/soat) va to'xtash
for t in $(seq 1 12); do adb emu geo fix 69.2$t 41.31 400 8 22; sleep 1; done
sleep 3; adb exec-out screencap -p > $OUT/t1_harakat.png
for t in $(seq 1 25); do adb emu geo fix 69.2 41.31 400 8 0; sleep 1; done
sleep 2; adb exec-out screencap -p > $OUT/t2_toxtagan.png
adb shell pidof $PKG >/dev/null && echo "OK oxirida" || echo "ILOVA YOPILDI oxirida"
adb logcat -d > $OUT/logcat.txt
echo "=== CRASH ==="
grep -n -A45 "FATAL EXCEPTION\|Fatal signal" $OUT/logcat.txt | head -220
echo "=== DIAG ==="
grep -n "avtolauncher\|Diag\|Ko'rinish\|XATO" $OUT/logcat.txt | grep -iv "chatty" | tail -60
exit 0
