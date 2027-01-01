#!/bin/bash
mkdir -p shots; PK=com.ghaida.alive
shot() { adb exec-out screencap -p > shots/$1.png; }
cat > find.py <<'P'
import sys,re,xml.etree.ElementTree as E
w=sys.argv[1].lower();N=[(n.get('text','').lower(),n.get('content-desc','').lower(),n) for n in E.parse('u.xml').iter('node')]
def at(n):
    a=list(map(int,re.findall(r'\d+',n.get('bounds'))));return (a[0]+a[2])//2,(a[1]+a[3])//2
if any("responding" in t for t,_,_ in N):
    for t,_,n in N:
        if t in('close app','wait'):print('X',*at(n));sys.exit()
for t,d,n in N:
    if (t==w[1:] if w[0]=='=' else w in t or w in d):print('T',*at(n));break
P
tap() { # text, tries, "look"
  for i in $(seq 1 ${2:-8}); do
    adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml u.xml >/dev/null 2>&1
    set -- "$1" "$2" "$3" $(python3 find.py "$1")
    if [ "$4" = X ]; then echo "closing a system dialog"; adb shell input tap $5 $6
    elif [ "$4" = T ]; then [ "$3" = look ] || { adb shell input tap $5 $6; PX=$5; PY=$6; }; sleep 1.5; return 0; fi
    set -- "$1" "$2" "$3"; sleep 1.5
  done; echo "TAP NOT FOUND: $1"; grep -oE 'text="[^"]+"' u.xml | head -12; shot missing_$RANDOM; return 1; }
sudo apt-get install -yq ffmpeg imagemagick >/dev/null 2>&1
ffmpeg -loglevel error -y -f lavfi -i testsrc=s=720x1280:d=4 -f lavfi -i "sine=300:d=4" -c:v libx264 -pix_fmt yuv420p -c:a aac -shortest clip.mp4
convert -size 900x1200 gradient:skyblue-tan -fill '#c68863' -draw 'circle 450,450 450,300' -fill '#245' -draw 'roundrectangle 250,620 650,1200 80,80' tall.jpg
convert tall.jpg -rotate 90 wide.jpg
python3 mock.py > mock.txt 2>&1 & MOCK=$!
for i in $(seq 1 30); do adb shell "mkdir -p /sdcard/Movies" 2>/dev/null && break; sleep 2; done; adb shell settings put global hide_error_dialogs 1; sleep 35
adb install -r "$1"; adb shell pm grant $PK android.permission.POST_NOTIFICATIONS; adb logcat -c
adb shell am start -W -n $PK/.MainActivity --es base http://10.0.2.2:8099 | grep Status; sleep 2; shot 1_start
D=/sdcard/Android/data/$PK/files; adb shell mkdir -p $D; for f in tall wide; do adb push $f.jpg $D/; done; adb shell chmod 666 $D/*.jpg
tap "اختيار صورة"; sleep 3; shot 2_picker; adb shell input keyevent BACK; sleep 1
open() { adb shell am start -n $PK/.MainActivity --es base http://10.0.2.2:8099 --es photo $1.jpg >/dev/null; sleep 3; }
down() { adb shell input swipe 500 1900 500 500 300; sleep 1; }
up() { adb shell input swipe 500 500 500 1900 300; sleep 1; }
count() { adb shell "content query --uri content://media/external/video/media --projection _display_name:relative_path:is_pending:duration"; }
open tall; shot 3_photo; down; shot 4_options
tap "حرّك الصورة ("; sleep 1; shot 5_needagree; tap "كل من في الصورة"; tap "حرّك الصورة ("; sleep 1; shot 6_key
tap "خانة المفتاح"; adb shell input text BADKEY1234567; adb shell input keyevent BACK; sleep 1; tap "فحص وحفظ"; sleep 2; shot 7_badkey
tap "خانة المفتاح"; adb shell input keyevent --longpress $(printf '67 %.0s' $(seq 1 16)); adb shell input text GOODKEY123456; adb shell input keyevent BACK; sleep 1; tap "فحص وحفظ"; sleep 3; up; shot 8_working
adb shell dumpsys activity services $PK | grep -m1 isForeground
sleep 14; shot 9_done; echo "AFTER 1"; count
open wide; down; tap "=10 ث"; tap "=عادية"; tap "أو اكتب الحركة"; adb shell input text "waves%sslowly"; adb shell input keyevent BACK; sleep 1; down; shot 10_own; tap "كل من في الصورة"; tap "حرّك الصورة ("
sleep 2; adb shell input keyevent HOME; sleep 10; adb shell cmd statusbar expand-notifications; sleep 2; shot 11_notice; adb shell cmd statusbar collapse; adb shell am start -n $PK/.MainActivity >/dev/null; sleep 3; shot 12_wide; echo "AFTER 2"; count
tap "حركة ثانية"; down; tap "حرّك الصورة ("; sleep 10; shot 13_refused; tap "=تم"
down; tap "حرّك الصورة ("; sleep 10; shot 14_quota; tap "=تم"; echo "AFTER 4"; count
kill $MOCK; cat mock.txt; grep -c ^POST mock.txt
adb logcat -d | grep -A14 "FATAL EXCEPTION" | head -40
exit 0
