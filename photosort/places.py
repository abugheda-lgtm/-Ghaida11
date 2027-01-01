"""Offline place names in Arabic, from GeoNames (CC BY 4.0)."""
import io, urllib.request, zipfile
get = lambda f: zipfile.ZipFile(io.BytesIO(urllib.request.urlopen(f'https://download.geonames.org/export/dump/{f}.zip').read()))
GULF = {'SA', 'AE', 'KW', 'QA', 'BH', 'OM', 'YE', 'JO', 'EG', 'IQ'}
rows = {}
for l in io.TextIOWrapper(get('cities1000').open('cities1000.txt'), 'utf8'):
    c = l.rstrip('\n').split('\t'); pop = int(c[14] or 0)
    if c[7] in ('PPLX', 'PPLH', 'PPLQ', 'PPLW') or (c[8] not in GULF and pop < 5000): continue
    rows[c[0]] = [float(c[4]), float(c[5]), pop, c[1], c[8]]
best = {}
for l in io.TextIOWrapper(get('alternateNamesV2').open('alternateNamesV2.txt'), 'utf8'):
    c = l.rstrip('\n').split('\t')
    if c[2] != 'ar' or c[1] not in rows: continue
    if '1' in (c[6], c[7]): continue
    s = (c[4] == '1', c[5] == '1', -len(c[3]))
    if c[1] not in best or s > best[c[1]][0]: best[c[1]] = (s, c[3])
with open('places.tsv', 'w', encoding='utf8') as o:
    for i, (a, b, p, n, k) in rows.items(): o.write(f'{a:.3f}\t{b:.3f}\t{p}\t{best[i][1] if i in best else n}\t{k}\n')
print(len(rows), 'places,', len(best), 'with an Arabic name')
