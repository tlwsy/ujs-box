"""Build a portable, offline copy of the editor using the exact Android asset."""
from pathlib import Path
import json

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
MAP = ROOT / 'androidApp/src/main/assets/campus.geojson'
ROUTES = HERE.parent / 'bus-route-editor/ujs-campus-bus-catalog-smoothed.json'
OUT = ROOT / 'build/campus/campus-editor.html'


def bundle():
    html = (HERE / 'index.html').read_text(encoding='utf8')
    html = html.replace('<link rel="stylesheet" href="editor.css">',
                        '<style>' + (HERE/'editor.css').read_text(encoding='utf8') + '</style>')
    for name in ('geometry', 'renderer', 'editor'):
        source = (HERE / f'{name}.js').read_text(encoding='utf8')
        html = html.replace(f'<script src="{name}.js"></script>', '<script>' + source + '</script>')
    data = dict(map=json.loads(MAP.read_text(encoding='utf8')), lines=json.loads(ROUTES.read_text(encoding='utf8'))['lines'])
    content = json.dumps(data, ensure_ascii=False, separators=(',', ':')).replace('<', r'\u003c')
    html = html.replace('>null</script>', '>' + content + '</script>')
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(html, encoding='utf8', newline='\n')
    print(OUT)


if __name__ == '__main__':
    bundle()
