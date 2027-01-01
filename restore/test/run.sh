#!/bin/bash
mkdir -p shots; PK=com.ghaida.restore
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
python3 - <<'P'
import os,io,numpy as np
from PIL import Image,ImageFilter
from skimage import data
from sklearn.datasets import load_sample_image as L
os.makedirs('old',exist_ok=True); rng=np.random.default_rng(2)
def age(n,im,size,blur,noise,q,grey=False,fade=False):
    im=im.convert('RGB'); k=size/max(im.size); im=im.resize((round(im.width*k),round(im.height*k)),Image.LANCZOS).filter(ImageFilter.GaussianBlur(blur))
    a=np.asarray(im).astype(float)
    if grey: a=np.repeat(a.mean(2,keepdims=True),3,2)
    if fade: a=a*[0.62,0.55,0.42]+[78,66,50]
    a+=rng.normal(0,noise,a.shape[:2]+((1,) if grey else (3,)))
    Image.fromarray(a.clip(0,255).astype('uint8')).save(f'old/{n}.jpg',quality=q)
a=Image.fromarray(data.astronaut())
age('1_face',a,300,0.9,5,45); age('2_bw',a,420,1.3,9,55,grey=True); age('3_faded',Image.fromarray(L('china.jpg')),460,1.1,6,50,fade=True); age('4_big',Image.fromarray(L('china.jpg')).resize((1600,1068)),1600,4,4,80)
P
for i in $(seq 1 30); do adb shell "mkdir -p /sdcard/Pictures" 2>/dev/null && break; sleep 2; done; adb shell settings put global hide_error_dialogs 1; sleep 30
adb install -r "$1" | tail -1; adb shell pm grant $PK android.permission.POST_NOTIFICATIONS; adb logcat -G 8M; adb logcat -c
adb shell am start -W -n $PK/.MainActivity | grep Status; sleep 3; shot 1_start; adb shell mkdir -p /sdcard/Android/data/$PK/files; adb push old/. /sdcard/Android/data/$PK/files/ | tail -1; adb shell am force-stop $PK
go() { adb shell am start -W -n $PK/.MainActivity --ez test true --ei mode $1 | grep Status; sleep 3; tap "رمّم 4" || exit 1; sleep 12; shot 2_working_$1
  for i in $(seq 1 200); do [ $(adb logcat -d -s Restore:V | grep -cE "MADE|FAILED") -ge $2 ] && break; sleep 5; done; adb logcat -d -s Restore:V | tail -6; sleep 3; adb shell dumpsys meminfo $PK | grep -m1 "TOTAL PSS"; shot 3_done_$1
  mkdir -p res$1; for n in 1_face 2_bw 3_faded 4_big; do adb pull "/sdcard/Pictures/صور مرمّمة/$n - 4K.jpg" res$1/$n.jpg >/dev/null 2>&1; done; adb shell 'rm -rf /sdcard/Pictures/صور*'; adb shell am force-stop $PK; }
go 0 4; go 1 8
python3 - <<'P'
from PIL import Image
for n,box in [('1_face',(.3,.02,.62,.34)),('2_bw',(.3,.02,.62,.34)),('3_faded',(0,0,1,1)),('4_big',(.15,.2,.5,.55))]:
    s=Image.new('RGB',(1680,560))
    for i,f in enumerate([f'old/{n}.jpg',f'res0/{n}.jpg',f'res1/{n}.jpg']):
        try: im=Image.open(f).convert('RGB')
        except Exception as e: print('missing',f); continue
        print('SIZE',f,im.size); w,h=im.size; im=im.crop((int(box[0]*w),int(box[1]*h),int(box[2]*w),int(box[3]*h))); k=min(556/im.width,556/im.height); s.paste(im.resize((int(im.width*k),int(im.height*k)),Image.LANCZOS),(560*i,0))
    s.save(f'shots/9_{n}.png')
P
adb logcat -d | grep -A12 "FATAL EXCEPTION" | head -30
exit 0
