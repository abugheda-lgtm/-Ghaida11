#!/bin/bash
mkdir -p shots; PK=com.ghaida.film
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
sudo apt-get install -yq ffmpeg fonts-noto-core >/dev/null 2>&1; pip install -q pillow scikit-image scikit-learn 2>&1 | tail -1
python3 - <<'P'
import os
from PIL import Image
from skimage import data
from sklearn.datasets import load_sample_image as L
os.makedirs('pics',exist_ok=True)
S=[Image.fromarray(x).convert('RGB') for x in (L('china.jpg'),data.astronaut(),L('flower.jpg'),data.coffee(),data.chelsea())]
S+=[S[0].crop((200,0,440,427)),S[2].crop((0,100,640,300)),S[1].crop((60,0,360,512))]
for i in range(200): S[i%8].resize([int(k*2) for k in S[i%8].size]).save(f'pics/p{i:03d}.jpg',quality=90)
open('pics/p999.jpg','wb').write(b'not a picture')
P
ffmpeg -loglevel error -y -f lavfi -i "sine=440:r=44100:d=12" pics/a.mp3; ffmpeg -loglevel error -y -f lavfi -i "sine=880:r=48000:d=9" -ac 2 pics/b.m4a
for i in $(seq 1 30); do adb shell "mkdir -p /sdcard/Pictures/Trip /sdcard/Music/Songs" 2>/dev/null && break; sleep 2; done; adb shell settings put global hide_error_dialogs 1; sleep 35
mkdir up; cp pics/*.jpg up/; adb push up/. /sdcard/Pictures/Trip/ | tail -1; adb push pics/a.mp3 pics/b.m4a /sdcard/Music/Songs/
adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null; sleep 4
adb install -r "$1"; adb shell pm grant $PK android.permission.POST_NOTIFICATIONS; adb logcat -c
adb shell am start -W -n $PK/.MainActivity --ei h 360 | grep Status; sleep 2; shot 01_start
tap "ألبوم كامل" || exit 1; sleep 2; shot 02_tree
tap "=Pictures" 4 || { tap "show roots" 3; tap "sdk_gphone" 3; tap "=Pictures" 4; }; tap "=Trip" 4 || exit 1; tap "use this folder" || exit 1; tap "=allow" || exit 1; sleep 15; shot 03_photos
tap "الصور (200)" 4 look && echo "PHOTOS OK"
tap "=5 ثواني"; tap "=3 ثواني"; adb shell input swipe 500 1800 500 900; sleep 1; tap "=بدون" || exit 1; adb shell input text "Trip2027"; tap "=حفظ"; sleep 1; shot 04_settings
adb shell input swipe 500 900 500 1500; sleep 1; tap "إضافة ملفات صوت" || exit 1; sleep 2; tap "=a.mp3" 3 || { tap "show roots" 3; tap "=audio" 3; sleep 2; tap "=unknown" 3; sleep 1; tap "=songs" 3; sleep 1; tap "=a.mp3" 3 || exit 1; }; sleep 3; shot 05_sound
adb shell input swipe 500 1000 500 1700; sleep 1; tap "=معاينة"; sleep 9; shot 06_preview; sleep 4; shot 07_preview; adb shell input tap $PX $PY; sleep 2
tap "اصنع الفيلم" || exit 1; sleep 10; shot 08_making; adb shell input keyevent HOME
for i in $(seq 1 420); do adb logcat -d -s Film:V | grep -qE "MADE|FAILED" && break; sleep 3; done; adb logcat -d -s Film:V | tail -30
adb shell am start -n $PK/.MainActivity >/dev/null; sleep 3; shot 09_done
f=$(adb shell 'ls /sdcard/Movies/*/*.mp4' | tr -d '\r' | head -1); echo "FILE $f"; adb pull "$f" film.mp4 >/dev/null
adb shell dumpsys meminfo $PK | grep -E "TOTAL PSS|Graphics:"
echo "PROBE $(ffprobe -v error -show_entries stream=codec_name,width,height,r_frame_rate,duration,sample_rate,nb_frames -of csv=p=0 film.mp4 | tr '\n' ' ')"
# one strip per transition: title 5 s, then 3 s per photo
ffmpeg -loglevel error -y -i film.mp4 -vf "select='lt(mod(t-3.9+30,3),1.1)*gt(t,3.8)',select='not(mod(n,6))',scale=270:-1,tile=6x15" -frames:v 1 -vsync 0 shots/10_strip.png
ffmpeg -loglevel error -y -ss 2.5 -i film.mp4 -frames:v 1 shots/11_title.png; ffmpeg -loglevel error -y -ss 12.4 -i film.mp4 -frames:v 1 shots/12_frame.png; ffmpeg -loglevel error -y -ss 21 -i film.mp4 -frames:v 1 shots/13_frame.png
adb logcat -d | grep -A12 "FATAL EXCEPTION" | head -30
exit 0
