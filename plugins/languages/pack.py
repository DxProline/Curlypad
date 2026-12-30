"""python -I pack.py <bundles out/> <licenses/> <output> [id...]: the ZIPs, the same way as plugins/build.py of Curlypad 2.0.0."""
import hashlib, json, pathlib, sys, zipfile
from concurrent.futures import ProcessPoolExecutor
MIN = '2.1.0'
PLUGINS = json.loads((pathlib.Path(__file__).parent / 'plugins.json').read_text('utf-8'))
order = lambda f: (f.name.lower(), f.name)
def pack(job):
    key, bundles, licenses, output = job
    p = PLUGINS[key]; root = bundles / key
    files = {'worker.js': (root / 'worker.js').read_bytes()}
    files['plugin.json'] = json.dumps(dict(id=key, name=p['name'], version=p['version'], minCurlypadVersion=MIN, languages=p['languages'], entry='worker.js', license=p['license'], source=p['source']), indent=2).encode()
    for f in sorted((f for f in root.rglob('*') if f.is_file() and f != root / 'worker.js'), key=lambda f: (f.relative_to(root).as_posix().lower(), f.relative_to(root).as_posix())): files[f.relative_to(root).as_posix()] = f.read_bytes()
    for f in sorted((licenses / key).glob('*'), key=order): files['licenses/' + f.name] = f.read_bytes().replace(b'\r\n', b'\n')
    target = output / f"{key}-{p['version']}.zip"
    with zipfile.ZipFile(target, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for path, data in files.items():
            e = zipfile.ZipInfo(path, (2026, 12, 30, 0, 0, 0)); e.create_system = 0
            z.writestr(e, data, zipfile.ZIP_DEFLATED, 9)
    data = target.read_bytes()
    return f'{key} {len(data)} {sum(map(len, files.values()))} {hashlib.sha256(data).hexdigest()}'
if __name__ == '__main__':
    a, b, c = map(pathlib.Path, sys.argv[1:4]); c.mkdir(parents=True, exist_ok=True)
    with ProcessPoolExecutor() as pool:
        for line in pool.map(pack, [(k, a, b, c) for k in (sys.argv[4:] or PLUGINS) if (a / k / 'worker.js').exists()]): print(line)
