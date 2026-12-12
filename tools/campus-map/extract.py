"""Build an offline WGS84 campus layer from a local, reviewed Overpass snapshot.

Writes a candidate file, never overwrites the live editor/app data by default.
See README.md for provenance, exact query and release checklist. Python 3.10+.
"""
import argparse
from collections import Counter
from pathlib import Path
import json
import re

BOUNDARY = 286014325
REVIEWED = Path(__file__).resolve().parents[2] / 'androidApp/src/main/assets/campus.geojson'
# Match dormitory clusters to the campus guide, not every OSM apartment block.
DORMS = {
    550983434, 550983424, 550983503, 550983508, 550983506, 550983459, 550983401, 550983507, 550983447,
    550983417, 550983431, 550983436, 550983493, 550983418, 550983471, 550983450,
    550983462, 550983440, 550983460, 550986569, 550983466, 550983479, 550983686,
    550986565, 550986566, 550986577, 1484074507, 1484074508, 1503607908,
}
SHORT_NAMES = {
    '学生第六食堂/润江缘食堂': '六食堂', '学生第四食堂': '四食堂', '流体': '流体中心',
    '江苏大学电气院': '电气学院', '江苏大学计算机院': '计算机学院',
}
MAIN = {'耒耜大楼', '京江楼', '图书馆', '六食堂', '三山楼', '三江楼', '讲堂群', '主楼', '体育馆', '西山足球场',
        '东山操场', '梅园', '静湖', '京江操场', '研究生院', '四食堂', '三岔口', '大礼堂'}


def coordinates(way):
    return [[p['lon'], p['lat']] for p in way['geometry']]


def inside(point, ring):
    x, y = point
    return sum((ay > y) != (by > y) and x < ax + (bx-ax)*(y-ay)/(by-ay)
               for (ax, ay), (bx, by) in zip(ring, ring[1:])) % 2 == 1


def oriented(ring, outer=True):
    if len(ring) < 4 or ring[0] != ring[-1]:
        raise ValueError('Non-closed polygon: check current OSM geometry')
    area = sum(x*b - y*a for (x, y), (a, b) in zip(ring, ring[1:]))
    return ring if (area > 0) == outer else ring[::-1]


def classify(way, name):
    t = way['tags']
    if 'building' in t:
        if float(t.get('height', 10)) <= 2:  # library steps and underground courtyard
            return None
        if '食堂' in name:
            return 'dining'
        if re.fullmatch(r'[A-G]\d+', name) or way['id'] in DORMS:
            return 'dorm'
        return 'building'
    if t.get('highway') == 'service':
        return 'road' if name or way['id'] in (327916209, 327916206, 1486114101, 1486114094, 788783873) else 'street'
    if t.get('highway') in ('footway', 'cycleway', 'steps', 'path'):
        return 'path'
    if t.get('natural') == 'water':
        return 'water'
    if t.get('leisure') in ('pitch', 'ice_rink'):
        return 'sport'
    if t.get('landuse') in ('grass', 'meadow') or t.get('natural') in ('grassland', 'wood', 'scrub') or t.get('leisure') == 'park':
        return 'green'
    return None


def build(data):
    if data.get('remark'):
        raise ValueError('Incomplete Overpass response')
    # Manually reviewed points and footprints belong to the editor, not the OSM feed.
    reviewed = json.loads(REVIEWED.read_text(encoding='utf8'))
    entries = data['elements']
    border = oriented(coordinates(next(e for e in entries if e['type'] == 'way' and e['id'] == BOUNDARY)))
    features = []

    def add(key, kind, name, rank, shape, points, **extra):
        features.append(dict(type='Feature', id=key, properties=dict(kind=kind, name=name, rank=rank, **extra),
                             geometry=dict(type=shape, coordinates=points)))

    add(f'w{BOUNDARY}', 'campus', '江苏大学', 1, 'Polygon', [border])
    for w in entries:
        t = w['tags']
        name = t.get('name', '').split('（')[0]
        name = SHORT_NAMES.get(name, name.removeprefix('江苏大学'))
        key = w['type'][0] + str(w['id'])
        if w['type'] == 'node':
            point = [w['lon'], w['lat']]
            if w['id'] == 13623546836:  # stop sign at the already labelled junction
                continue
            if inside(point, border) and (name in {'三岔口', '电气学院', '计算机学院', '学海打印店'} or 'shop' in t or 'amenity' in t):
                add(key, 'poi', name, 1 if name in MAIN else 3, 'Point', point)
            continue
        kind = classify(w, name)
        if not kind:
            continue
        if w['type'] == 'relation':
            if kind != 'building':
                continue
            outer = [m for m in w['members'] if m['role'] == 'outer']
            if len(outer) != 1:
                raise ValueError(f'Review multipolygon {key}')
            coords = coordinates(outer[0])
            holes = [oriented(coordinates(m), False) for m in w['members'] if m['role'] == 'inner']
        else:
            coords, holes = coordinates(w), []
        if not any(inside(point, border) for point in coords):
            continue
        if not all(119.5005 <= x <= 119.5218 and 32.1945 <= y <= 32.2112 for x, y in coords):
            continue
        if kind in ('road', 'street', 'path'):
            add(key, kind, name, 1 if kind == 'road' else 3, 'LineString', coords)
        else:
            rank = 1 if name in MAIN else 3 if kind == 'dorm' or not name else 2
            # The parcel pickup point moved to a separate marker. Keep the old building.
            if w['id'] == 550983463 and name == '菜鸟驿站':
                name = ''
            add(key, kind, name, rank, 'Polygon', [oriented(coords), *holes])
    features.extend(f for f in reviewed['features'] if f['id'].startswith(('ujs-', 'edit-')))
    return dict(type='FeatureCollection', schema=1, snapshot=data['osm3s']['timestamp_osm_base'],
                license='https://opendatacommons.org/licenses/odbl/1-0/',
                attribution='© OpenStreetMap contributors · ODbL 1.0 · https://www.openstreetmap.org/copyright',
                revision=reviewed.get('revision', 'initial'), features=features)


def write(layer, dest):
    # One feature per line keeps reviews of campus edits readable.
    compact = lambda x: json.dumps(x, ensure_ascii=False, separators=(',', ':'), allow_nan=False)
    head = compact({k: v for k, v in layer.items() if k != 'features'})[:-1]
    rows = ',\n'.join(map(compact, layer['features']))
    dest.write_text(head + ',"features":[\n' + rows + '\n]}\n', encoding='utf8', newline='\n')
    print(layer['snapshot'], Counter(f['properties']['kind'] for f in layer['features']))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('overpass', type=Path)
    parser.add_argument('candidate', type=Path)
    args = parser.parse_args()
    write(build(json.loads(args.overpass.read_text(encoding='utf8'))), args.candidate)
