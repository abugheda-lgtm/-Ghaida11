#!/bin/bash
mkdir -p shots; PK=com.ghaida.voice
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
sudo apt-get install -yq ffmpeg espeak-ng >/dev/null 2>&1
ffmpeg -loglevel error -y -f lavfi -i "sine=440:r=44100:d=60" -ac 2 -af volume=4 tone.mp3
espeak-ng -v ar "السلام عليكم ورحمة الله وبركاته، هذه محاضرة تجريبية لاختبار تسريع الصوت" -w v.wav; ffmpeg -loglevel error -y -i v.wav -c:a libopus lecture.ogg
ffmpeg -loglevel error -y -f lavfi -i testsrc=d=5 -f lavfi -i "sine=300:r=48000:d=5" -c:v libx264 -c:a aac -shortest clip.mp4
for i in $(seq 1 30); do adb shell "mkdir -p /sdcard/Download" 2>/dev/null && break; sleep 2; done; adb shell settings put global hide_error_dialogs 1; sleep 35
adb push tone.mp3 /sdcard/Download/; adb push lecture.ogg /sdcard/Download/; adb push clip.mp4 /sdcard/Download/
adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null; sleep 4
adb install -r "$1"; adb shell pm grant $PK android.permission.POST_NOTIFICATIONS; adb logcat -c
adb shell am start -W -n $PK/.MainActivity | grep Status; sleep 2; shot 1_start
pick() { tap "اختيار ملف" || exit 1; sleep 2; tap "=$1" 4 || { tap "show roots" 3; tap "=downloads" 3; tap "=$1" 4 || exit 1; }; sleep 2; }
saved() { adb pull "/sdcard/Music/مسرّع الصوت/$1" out.m4a >/dev/null 2>&1; echo "SAVED $1 $(ffprobe -v error -show_entries stream=codec_name,sample_rate,channels,duration -of csv=p=0 out.m4a)"
  ffmpeg -loglevel error -y -i out.m4a -ac 1 -f s16le out.raw; python3 - "$2" "$3" <<'P'
import sys,numpy as np
x=np.fromfile('out.raw','<i2').astype(float);r=int(float(sys.argv[2]));n=len(x);m=x[n//4:n*3//4];f=np.fft.rfft(m*np.hanning(len(m)));print('PITCH %.1f want %s level %.0f'%(np.argmax(abs(f))*r/len(m),sys.argv[1],abs(m).max()))
P
}
pick tone.mp3; shot 2_open; tap "=تشغيل" || exit 1; sleep 5; shot 3_playing
adb shell dumpsys audio | grep -E "u/pid:.*started|state:started" | head -3; adb shell dumpsys activity services $PK | grep -m1 isForeground
adb shell input keyevent HOME; sleep 4; adb shell am start -n $PK/.MainActivity >/dev/null; sleep 2; shot 4_back; adb shell input tap $PX $PY; sleep 1; tap "=تشغيل" 4 look && echo "PAUSED OK"
for i in 1 2 3 4; do tap "زيادة حدة الصوت"; done; adb shell input swipe 500 1900 500 900; sleep 1; shot 5_settings
tap "حفظ نسخة"; { tap "تم الحفظ" 15 look || exit 1; }; shot 6_saved; tap "=تم"; saved "tone - 1.5x.m4a" 493.9 44100
adb shell input swipe 500 900 500 2000; pick clip.mp4; adb shell input swipe 500 900 500 2000; tap "=2x"; adb shell input swipe 500 1900 500 900; tap "رجّع الإعدادات"; adb shell input swipe 500 900 500 2000; tap "=2x"; adb shell input swipe 500 1900 500 900
tap "حفظ نسخة"; { tap "تم الحفظ" 15 look || exit 1; }; tap "=تم"; saved "clip - 2x.m4a" 300 48000
adb shell input swipe 500 900 500 2000; pick lecture.ogg; adb shell input swipe 500 1900 500 900; for i in 1 2 3 4 5 6; do tap "زيادة وضوح"; done; tap "حفظ نسخة"; { tap "تم الحفظ" 15 look || exit 1; }; tap "=تم"; saved "lecture - 2x.m4a" voice 48000; shot 7_lecture
ffprobe -v error -show_entries format=duration -of csv=p=0 lecture.ogg
adb logcat -d | grep -A12 "FATAL EXCEPTION" | head -30
exit 0
