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
printf '%s\n' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>" '<map>' '<boolean name="setup_done" value="true" />' '<boolean name="test_ignore_bt" value="true" />' '<boolean name="test_weather" value="true" />' '<int name="home_asked" value="99999" />' '</map>' > /tmp/dash.xml
adb push /tmp/dash.xml /data/local/tmp/dash.xml
adb emu geo fix 69.2401 41.2995 || true
adb shell am start -n $PKG/.MainActivity; sleep 14
# Birinchi ochilish: asosiy ekran so'rovi o'zi chiqishi kerak
adb exec-out screencap -p > $OUT/h1_sorov.png
adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | grep -o 'text="[^"]\+"' | head -12 | sed "s/^/SOROV MATNI: /"
echo "ASOSIY EKRAN (oldin): $(adb shell cmd role holders android.app.role.HOME 2>/dev/null; adb shell cmd package resolve-activity -c android.intent.category.HOME -a android.intent.action.MAIN | grep -m1 packageName)"
adb shell dumpsys activity activities | grep -m1 -i "ResumedActivity" | sed 's/^/OLDINGI OYNA: /'
taptext() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1; P=$(python3 - "$1" <<'PY'
import re,sys
try: s=open('/tmp/u.xml',encoding='utf-8',errors='ignore').read()
except Exception: s=''
m=re.search(r'text="'+sys.argv[1]+r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',s)
if m: print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2)
PY
); echo "bosildi '$1': $P"; [ -n "$P" ] && adb shell input tap $P; sleep 2; }
taptext "Avto Launcher"; taptext "Set as default"; sleep 3
adb exec-out screencap -p > $OUT/h2_keyin.png
echo "ASOSIY EKRAN (keyin): $(adb shell cmd package resolve-activity -c android.intent.category.HOME -a android.intent.action.MAIN | grep -m1 packageName)"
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
diag() { adb shell run-as $PKG cat cache/diag.txt 2>/dev/null; }
waitdiag() { # $1 = qidiriladigan yozuv, $2 = nom
  T0=$(date +%s); N0=$(diag | grep -c "$1")
  for i in $(seq 1 30); do
    sleep 1
    if [ "$(diag | grep -c "$1")" -gt "$N0" ]; then echo "$2: $(( $(date +%s)-T0 )) s"; return; fi
  done
  echo "$2: 30 s ichida BO'LMADI"
}
adb exec-out screencap -p > $OUT/o0_online.png
# 0) Bluetooth ulanmagan: AvtoVideo boshlanmasligi kerak
adb shell am force-stop $PKG
printf '%s\n' "sed -i 's/test_ignore_bt\" value=\"true/test_ignore_bt\" value=\"false/' shared_prefs/dash.xml" > /tmp/flip.sh; adb push /tmp/flip.sh /data/local/tmp/flip.sh >/dev/null
timeout 20 adb shell run-as $PKG sh /data/local/tmp/flip.sh
printf '%s\n' "sed -i 's/test_ignore_bt\" value=\"false/test_ignore_bt\" value=\"true/' shared_prefs/dash.xml" > /tmp/flop.sh; adb push /tmp/flop.sh /data/local/tmp/flop.sh >/dev/null
adb shell run-as $PKG cat shared_prefs/dash.xml | grep test_ignore
adb shell am start -n $PKG/.MainActivity; sleep 12
adb shell svc wifi disable; adb shell svc data disable
waitdiag "Bluetooth ulanmagan" "BT YO'Q, INTERNET YO'Q -> kutish yozuvi"
sleep 6; diag | grep -c "AvtoVideo papkasidan qo'yilmoqda" | sed 's/^/BT YOQ PAYTDA QOYILGANLAR SONI (oxirgi): /'
adb exec-out screencap -p > $OUT/o0b_bt_yoq.png
adb shell svc wifi enable; adb shell svc data enable; sleep 10
adb shell am force-stop $PKG
timeout 20 adb shell run-as $PKG sh /data/local/tmp/flop.sh
adb shell run-as $PKG cat shared_prefs/dash.xml | grep test_ignore
adb shell am start -n $PKG/.MainActivity; sleep 12
# 1) Wi-Fi ulangan, lekin internet yo'q (modem internetsiz)
adb root >/dev/null 2>&1; sleep 3; adb wait-for-device
for t in iptables ip6tables; do adb shell $t -I OUTPUT -p tcp --dport 443 -j REJECT; adb shell $t -I OUTPUT -p tcp --dport 80 -j REJECT; done
waitdiag "AvtoVideo papkasidan qo'yilmoqda" "WI-FI BOR, INTERNET YO'Q -> AvtoVideo"
sleep 3; adb exec-out screencap -p > $OUT/o1a_wifi_internetsiz.png
for t in iptables ip6tables; do adb shell $t -D OUTPUT -p tcp --dport 443 -j REJECT; adb shell $t -D OUTPUT -p tcp --dport 80 -j REJECT; done
waitdiag "Internet qaytdi" "INTERNET QAYTDI -> YouTube"
sleep 5
# 2) Tarmoq umuman yo'q
adb shell svc wifi disable; adb shell svc data disable
waitdiag "AvtoVideo papkasidan qo'yilmoqda" "TARMOQ YO'Q -> AvtoVideo"
sleep 4
# Boshqa ilova ochilganda AvtoVideo ovozi davom etishi kerak
audio() { adb shell dumpsys audio | grep "AudioPlaybackConfiguration" | grep "state:started" | grep -c "u/pid:$(adb shell dumpsys package $PKG | grep -m1 -o 'userId=[0-9]*' | cut -d= -f2)/" | sed "s/^/CHALINYAPTI ($1): /"; }
audio "launcherda"
adb shell am start -a android.settings.SETTINGS >/dev/null; sleep 8
audio "boshqa ilova, 8 s"; sleep 25; audio "boshqa ilova, 33 s - keyingi faylga o'tgan"
adb exec-out screencap -p > $OUT/o5_boshqa_ilova.png
adb shell dumpsys notification --noredact | grep -m3 -E "android.title=.*🎞|fon rejimida" | sed 's/^/BILDIRISHNOMA: /'
adb shell input keyevent 127; sleep 2; audio "pauza tugmasi"
adb shell input keyevent 126; sleep 2; audio "davom tugmasi"
adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 6
audio "launcherga qaytdi"
# To'liq ekrandan boshqa ilovaga
W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); WW=${W%x*}; HH=${W#*x}
adb shell input swipe $((WW*15/100)) $((HH*25/100)) $((WW*15/100)) $((HH*5/100)) 120; sleep 4
adb shell dumpsys activity activities | grep -m1 -i "ResumedActivity" | sed 's/^/OLDINGI OYNA: /'
audio "to'liq ekran"
adb shell am start -a android.settings.SETTINGS >/dev/null; sleep 8
audio "to'liq ekrandan boshqa ilova"
adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 6
audio "yana launcher"
diag | grep -E "AvtoVideo|Asosiy ekran" | tail -14 | sed "s/^/FON: /"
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
diag > $OUT/diag.txt; echo "=== DIAG FAYL ==="; tail -60 $OUT/diag.txt
echo "=== CRASH ==="
grep -n -A45 "FATAL EXCEPTION\|Fatal signal" $OUT/logcat.txt | head -220
echo "=== DIAG ==="
grep -n -A25 "AvtoDiag" $OUT/logcat.txt | grep -v "NetworkRequest" | head -300
exit 0
