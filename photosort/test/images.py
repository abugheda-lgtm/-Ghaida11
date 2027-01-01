"""Test pictures: public sample photos plus made-up documents."""
import os, random, urllib.request
from PIL import Image, ImageDraw, ImageFont, ImageFilter
from skimage import data, io
from sklearn.datasets import load_sample_image
os.makedirs('imgs', exist_ok=True)
S = lambda n, a: Image.fromarray(a).convert('RGB').save(f'imgs/{n}.jpg', quality=92)
S('P_astronaut', data.astronaut()); S('O_coffee', data.coffee()); S('D_page', data.page()); S('O_cat', data.chelsea())
S('V_china', load_sample_image('china.jpg')); S('V_flower', load_sample_image('flower.jpg'))
ar = ImageFont.truetype('/usr/share/fonts/truetype/noto/NotoNaskhArabic-Regular.ttf', 38)
W = 'المملكة العربية السعودية وزارة شهادة رقم التاريخ الاسم الموظف قرار إداري بناء على الصلاحيات الممنوحة نظاما وبعد الاطلاع يقرر ما يلي'.split()
random.seed(4)
def page():
    p = Image.new('RGB', (1200, 1600), (246, 244, 238)); d = ImageDraw.Draw(p)
    for i in range(20): d.text((1110, 90 + i*72), ' '.join(random.choice(W) for _ in range(random.randint(5, 10))), font=ar, fill=(35, 35, 45), anchor='ra')
    return p
page().save('imgs/D_arabic_scan.jpg')
t = Image.new('RGB', (2000, 2400), (120, 82, 50)); q = page().rotate(6, expand=True, fillcolor=(120, 82, 50)); t.paste(q, (300, 300)); t.filter(ImageFilter.GaussianBlur(1)).save('imgs/D_arabic_table.jpg')
c = Image.new('RGB', (1600, 1000), (214, 232, 220)); d = ImageDraw.Draw(c); f = Image.fromarray(data.astronaut()[0:200, 130:300]).resize((340, 400)); c.paste(f, (90, 330))
for i in range(7): d.text((1520, 80 + i*120), ' '.join(random.choice(W) for _ in range(5)), font=ar, fill=(30, 50, 40), anchor='ra')
d.text((600, 900), 'SPECIMEN 0000 0000 00', font=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf', 40), fill=(30, 50, 40)); c.save('imgs/D_card.jpg')
from sklearn.datasets import fetch_lfw_people
L = fetch_lfw_people(min_faces_per_person=60, color=True, resize=1.0, slice_=(slice(0, 250), slice(0, 250)))
k = {}
for a, t in zip(L.images, L.target):
    if k.get(t, 0) < 14: k[t] = k.get(t, 0) + 1; S(f'L_{t}_{k[t]}', (a * (255 if a.max() <= 1 else 1)).astype('uint8'))
import glob
for n, c in [('G2a', [0, 1]), ('G2b', [2, 3]), ('G3a', [4, 5, 6]), ('G3b', [7, 0, 2]), ('G5', [1, 3, 5, 7, 0])]:
    w = Image.new('RGB', (250 * len(c), 250))
    for j, t in enumerate(c): w.paste(Image.open(f'imgs/L_{t}_5.jpg').convert('RGB'), (250 * j, 0))
    w.resize((w.width * 2, 500)).save(f'imgs/{n}.jpg', quality=92)
for i in '139 285 632 724 785 802 872 885 1000 1268 1296 1353 1425 1490 1503 1532 1584 1675 1761 1818 1993 2006 2149 2153 2157 2261 2299 2431 2473 2532 2587 2592 2685 2923 3156 3255 3501 3553 3661 3845 4134 5037 5529'.split():
    try: urllib.request.urlretrieve(f'http://images.cocodataset.org/val2017/{int(i):012d}.jpg', f'imgs/x_{i}.jpg')
    except Exception as e: print(i, e)

import shutil
from PIL import ImageEnhance
shutil.copy('imgs/V_china.jpg', 'imgs/C_china_copy.jpg'); shutil.copy('imgs/L_2_3.jpg', 'imgs/C_face_copy.jpg')
q = Image.open('imgs/V_flower.jpg'); q.crop((12, 9, q.width, q.height)).save('imgs/S_flower2.jpg', quality=90); ImageEnhance.Brightness(q).enhance(1.1).save('imgs/S_flower3.jpg', quality=80)
Image.open('imgs/O_coffee.jpg').filter(ImageFilter.GaussianBlur(4)).save('imgs/B_blur.jpg'); ImageEnhance.Brightness(Image.open('imgs/x_632.jpg')).enhance(0.12).save('imgs/K_dark.jpg')
def gps(n, lat, lon):
    im = Image.open(f'imgs/{n}.jpg'); e = im.getexif(); g = e.get_ifd(0x8825)
    q = lambda v: (int(abs(v)), int(abs(v) * 60 % 60), round(abs(v) * 3600 % 60, 2))
    g[1] = 'N' if lat >= 0 else 'S'; g[2] = q(lat); g[3] = 'E' if lon >= 0 else 'W'; g[4] = q(lon); im.save(f'imgs/{n}.jpg', exif=e, quality=92)
for n, a, o in [('V_china', 24.7743, 46.7386), ('V_flower', 24.634, 46.55), ('O_cat', 21.5433, 39.1728), ('O_coffee', 18.2164, 42.5053), ('P_astronaut', 41.0082, 28.9784), ('D_page', 16.8892, 42.5511), ('x_285', 23.0, 50.5), ('x_139', 24.4672, 39.6111)]: gps(n, a, o)
