#!/bin/bash
# Drives the app on an emulator the way a person would.
set -u
mkdir -p shots; PK=com.ghaida.photosort
shot() { adb exec-out screencap -p > shots/$1.png; }
tap() { # by visible text
  for i in 1 2 3 4 5 6; do
    adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml u.xml >/dev/null 2>&1
    xy=$(python3 - "$1" <<'P'
import sys,re,xml.etree.ElementTree as E
for n in E.parse('u.xml').iter('node'):
    if (n.get('text','')==sys.argv[1][1:] if sys.argv[1][0]=='=' else n.get('text','').startswith(sys.argv[1])):
        a=list(map(int,re.findall(r'\d+',n.get('bounds'))));print((a[0]+a[2])//2,(a[1]+a[3])//2);break
P
); [ -n "$xy" ] && { adb shell input tap $xy; sleep 2; return 0; }; sleep 2
    adb shell settings put global hide_error_dialogs 1; w=$(python3 -c "
import re
m=re.search(r'text=.(Wait|Close app).[^>]*bounds=.\[(\d+),(\d+)\]\[(\d+),(\d+)\]',open('u.xml').read())
if m: print((int(m[2])+int(m[4]))//2,(int(m[3])+int(m[5]))//2)" 2>/dev/null); [ -n "$w" ] && { echo "closing a system dialog"; adb shell input tap $w; }
  done; echo "TAP NOT FOUND: $1"; grep -oE 'text="[^"]+"' u.xml | head -20; shot missing_$RANDOM; return 1; }
for i in $(seq 1 30); do adb shell "mkdir -p /sdcard/DCIM/Camera && touch /sdcard/DCIM/.ok" 2>/dev/null && adb shell ls /sdcard/DCIM/.ok >/dev/null 2>&1 && break; sleep 2; done; adb shell settings put global hide_error_dialogs 1; sleep 30
adb shell mkdir -p /sdcard/DCIM/Camera "/sdcard/Android/media/com.whatsapp/WhatsApp/Media/Images"
adb push imgs/. /sdcard/DCIM/Camera/ | tail -1
adb push imgs/D_page.jpg /sdcard/Android/media/com.whatsapp/WhatsApp/Media/Images/WA_page.jpg >/dev/null
adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null; sleep 8
adb install -r "$1"; adb shell appops set --uid $PK MANAGE_EXTERNAL_STORAGE allow; adb shell pm grant $PK android.permission.ACCESS_MEDIA_LOCATION; adb shell pm grant $PK android.permission.READ_MEDIA_IMAGES
before=$(adb shell find /sdcard/DCIM/Camera -type f | wc -l)
adb logcat -G 16M; adb logcat -c; adb shell am start -W -n $PK/.MainActivity; sleep 4; shot 1_home
tap "فرز كل صور الجوال" || { adb logcat -d | grep -iE "ANR in|AndroidRuntime" | head; exit 0; }
sleep 8; adb shell input keyevent HOME; sleep 15; adb shell dumpsys activity services com.ghaida.photosort | grep -m1 isForeground; shot h_background
for i in $(seq 1 240); do adb logcat -d -s PhotoSort:V | grep -q DONE && break; sleep 2; done; adb shell am start -n $PK/.MainActivity; sleep 4
adb logcat -d -s PhotoSort:V AndroidRuntime:E | tee shots/log.txt
shot 2_type; tap "التاريخ"; shot 3_date; tap "الدولة"; shot 4_country; tap "الوجوه"; shot 5_people
tap "تسمية هذا"; adb shell input text Fahad; tap "حفظ"; shot 6_named; swipe() { adb shell input swipe $1 250 $2 250 300; sleep 1; }; swipe 200 900; tap "المكررة"; shot a_same; tap "المتشابهة"; shot b_near; tap "غير الواضحة"; shot c_blur; tap "منخفضة"; shot d_low; tap "غير الواضحة"; tap "نقل هذا القسم"; tap "=نقل"; sleep 4; shot e_partial; tap "تم"; adb shell ls /sdcard/Pictures; adb shell input keyevent 4; sleep 2; tap "التراجع عن آخر"; tap "=تراجع"; sleep 3; tap "تم"; tap "فرز كل صور الجوال"; sleep 12
tap "نقل كل الأقسام"; shot 7_confirm; tap "=نقل"; sleep 4; shot 8_done
echo "== after move"; adb shell 'for d in /sdcard/Pictures/*/; do echo "$d $(ls "$d" | wc -l)"; done; ls /sdcard/Android/media/com.whatsapp/WhatsApp/Media/Images'
echo "gallery rows in albums: $(adb shell content query --uri content://media/external/images/media --projection _data | grep -c /Pictures/)"
echo "camera left: $(adb shell find /sdcard/DCIM/Camera -type f | wc -l) of $before"
tap "تم"; adb shell input keyevent 4; sleep 2; tap "التراجع عن آخر"; tap "=تراجع"; sleep 5; shot 9_undone; tap "تم"; echo "gallery rows after undo: $(adb shell content query --uri content://media/external/images/media --projection _data | grep -c /DCIM/Camera/)"; tap "فرز ألبومات"; shot f_albums; tap "Images"; tap "=ابدأ"; sleep 12; shot g_album
after=$(adb shell find /sdcard/DCIM/Camera -type f | wc -l); echo "== after undo: camera $after of $before; albums: $(adb shell 'ls /sdcard/Pictures')"
adb shell 'cd /sdcard/DCIM/Camera; md5sum *' | sort -k2 > a.txt; (cd imgs; md5sum *) | sort -k2 > b.txt; diff <(tr -d '\r' < a.txt | awk '{print $1,$2}') <(awk '{print $1,$2}' b.txt) && echo "undo restored every file exactly"
adb logcat -d | grep -A6 "FATAL EXCEPTION" | head
exit 0
