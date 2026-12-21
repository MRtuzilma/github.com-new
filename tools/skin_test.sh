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
printf '%s\n' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>" '<map>' '<boolean name="setup_done" value="true" />' '</map>' > /tmp/dash.xml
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
# Planshetga o'xshash o'lchamlarda karta
for cfg in "1024x600:160" "1280x720:213" "1920x1200:240" "2560x1800:320"; do
  sz=${cfg%%:*}; dn=${cfg##*:}
  adb shell wm size $sz; adb shell wm density $dn
  sleep 10
  adb exec-out screencap -p > $OUT/k_${sz}.png
  adb shell pidof $PKG >/dev/null && echo "OK $sz" || { echo "ILOVA YOPILDI $sz"; adb shell am start -n $PKG/.MainActivity; sleep 15; }
done
# Internetsiz pleyer: AvtoVideo papkasi va namunaviy videolar
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow
adb shell am force-stop $PKG; adb shell am start -n $PKG/.MainActivity; sleep 10
adb shell ls -ld /sdcard/AvtoVideo && echo "PAPKA BOR" || echo "PAPKA YO'Q"
adb shell mkdir -p /sdcard/AvtoVideo
for f in vid/*; do adb push "$f" /sdcard/AvtoVideo/ >/dev/null; done
adb shell content call --method scan_volume --uri content://media --arg external_primary >/dev/null 2>&1
for f in vid/*; do adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file:///sdcard/AvtoVideo/$(basename $f)" >/dev/null; done
sleep 5
T0=$(date +%s)
adb shell svc wifi disable; adb shell svc data disable
for i in $(seq 1 20); do
  sleep 1
  if adb logcat -d | grep -q "AvtoVideo papkasidan qo'yilmoqda"; then echo "INTERNETSIZ PLEYER $(( $(date +%s)-T0 )) s da yoqildi"; break; fi
done
sleep 4
adb exec-out screencap -p > $OUT/o1_list.png
# Kattalashtirish: video ustida tepaga surish
W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); WW=${W%x*}; HH=${W#*x}
adb shell input swipe $((WW*30/100)) $((HH*30/100)) $((WW*30/100)) $((HH*5/100)) 120
sleep 3; adb exec-out screencap -p > $OUT/o2_big.png
adb shell input swipe $((WW*30/100)) $((HH*20/100)) $((WW*30/100)) $((HH*60/100)) 120
sleep 3; adb exec-out screencap -p > $OUT/o3_small.png
adb shell svc wifi enable; adb shell svc data enable
sleep 12; adb exec-out screencap -p > $OUT/o4_online.png
adb shell wm size reset; adb shell wm density reset
adb shell pidof $PKG >/dev/null && echo "OK oxirida" || echo "ILOVA YOPILDI oxirida"
adb logcat -d > $OUT/logcat.txt
echo "=== CRASH ==="
grep -n -A45 "FATAL EXCEPTION\|Fatal signal" $OUT/logcat.txt | head -220
echo "=== DIAG ==="
grep -n -A25 "AvtoDiag" $OUT/logcat.txt | grep -v "NetworkRequest" | head -300
exit 0
