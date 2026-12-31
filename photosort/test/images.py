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
for i in '139 285 632 724 785 802 872 885 1000 1268 1296 1353 1425 1490 1503 1532 1584 1675 1761 1818 1993 2006 2149 2153 2157 2261 2299 2431 2473 2532 2587 2592 2685 2923 3156 3255 3501 3553 3661 3845 4134 4395 4765 5001 5037 5193 5477 5503 5529 5586'.split():
    try: urllib.request.urlretrieve(f'http://images.cocodataset.org/val2017/{int(i):012d}.jpg', f'imgs/x_{i}.jpg')
    except Exception as e: print(i, e)
