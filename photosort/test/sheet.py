import re
from PIL import Image, ImageDraw
N = ['GROUP', 'PAIR', 'PERSON', 'DOCS', 'VIEWS', 'OTHER']; r = {}
for l in open('shots/log.txt', encoding='utf8'):
    m = re.search(r'RESULT \S*/(\S+)\.jpg cat=(\d)', l)
    if m: r[m[1]] = int(m[2])
k = sorted((c, n) for n, c in r.items() if n != 'WA_page' and n[0] != 'L'); s = Image.new('RGB', (10*190, (len(k)+9)//10*200), 'white'); d = ImageDraw.Draw(s)
for i, (c, n) in enumerate(k):
    im = Image.open(f'imgs/{n}.jpg').convert('RGB'); im.thumbnail((186, 170)); x, y = i % 10*190, i//10*200; s.paste(im, (x, y+16)); d.text((x, y), f'{N[c]} {n}', fill=['purple', 'orange', 'red', 'blue', 'green', 'black'][c])
s.save('shots/sheet.jpg', quality=85)
