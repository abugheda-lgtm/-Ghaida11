#!/bin/bash
# Drives the app on an emulator with a virtual removable disk, through Android's folder permission.
mkdir -p shots; PK=com.jaber.fastcopy
shot() { adb exec-out screencap -p > shots/$1.png; }
tap() {
  for i in $(seq 1 ${2:-8}); do
    adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml u.xml >/dev/null 2>&1
    xy=$(python3 - "$1" <<'P'
import sys,re,xml.etree.ElementTree as E
for n in E.parse('u.xml').iter('node'):
    if n.get('text','').lower()==sys.argv[1][1:] if sys.argv[1][0]=='=' else sys.argv[1].lower() in (n.get('text','')+'|'+n.get('content-desc','')).lower():
        a=list(map(int,re.findall(r'\d+',n.get('bounds'))));print((a[0]+a[2])//2,(a[1]+a[3])//2);break
P
); [ -n "$xy" ] && { [ "$3" = look ] || adb shell input tap $xy; sleep 2; return 0; }; sleep 2
  done; echo "TAP NOT FOUND: $1"; grep -oE 'text="[^"]+"' u.xml | head -20; shot missing_$RANDOM; return 1; }
for i in $(seq 1 30); do adb shell "mkdir -p /sdcard/AAtest" 2>/dev/null && break; sleep 2; done; adb shell settings put global hide_error_dialogs 1; sleep 30
adb shell sm list-volumes; V=$(adb shell sm list-volumes public | tr -d '\r' | awk '{print $3}' | head -1); echo "volume $V"; [ -n "$V" ] || { adb shell sm set-virtual-disk true; for i in $(seq 1 20); do sleep 3; D=$(adb shell sm list-disks | tr -d "\r" | head -1); [ -n "$D" ] && break; done; echo "disk $D"; adb shell sm partition $D public; sleep 15; V=$(adb shell sm list-volumes public | tr -d "\r" | awk "{print \$3}" | head -1); echo "volume $V"; }; [ -n "$V" ] || exit 1
python3 - <<'P'
import os,random
random.seed(5)
for i in range(400):
    d=f'data/AAtest/صور {i%5}'; os.makedirs(d,exist_ok=True); open(f'{d}/IMG_{i}.jpg','wb').write(os.urandom(random.choice([900,40000,300000,900000])))
for i in range(6): open(f'data/AAtest/big{i}.jpg','wb').write(os.urandom(9000000))
open('data/AAtest/video.mp4','wb').write(os.urandom(90000000))
P
adb push data/AAtest/. /sdcard/AAtest/ | tail -1
adb install -r "$1"; adb shell appops set --uid $PK MANAGE_EXTERNAL_STORAGE allow; adb shell pm grant $PK android.permission.POST_NOTIFICATIONS
adb logcat -c; adb shell am start -W -n $PK/.MainActivity --ez saf true | grep Status; sleep 3; shot 1_phone
tap "الذاكرة الخارجية"; shot 2_connect; tap "فتح الذاكرة"; sleep 2; shot 3_picker; tap "Documents"; tap "use this folder" || exit 1; tap "=allow" || exit 1; sleep 2; shot 4_drive
tap "اختبار سرعة"; tap "نتيجة الاختبار" 40 look; shot 5_speed; tap "تم" 3
tap "الجهاز"; tap "تحديد AAtest"; shot 6_selected; tap "نسخ 1"; tap "تخطي ما له"; sleep 1; shot 7_progress
tap "أخرج الذاكرة" 60 look; shot 8_done; grep -oE 'text="[^"]*(اكتمل|متوسط)[^"]*"' u.xml; tap "تم" 3
sum() { adb shell "cd $1 && find . -type f -exec md5sum {} +" | tr -d '\r' | sort -k2; }
sum /sdcard/AAtest > a.txt; sum /storage/$V/Documents/AAtest > b.txt; wc -l a.txt b.txt; cmp a.txt b.txt && echo "COPY IDENTICAL"
adb shell ls /storage/$V/Documents
adb logcat -d | grep -A8 "FATAL EXCEPTION" | head -20
exit 0
