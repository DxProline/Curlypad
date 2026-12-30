"""Makes the plugin packages. python -I build.py <folder with the bundled runtimes> <output folder>

The runtimes come from npm (versions in the table below), bundled with esbuild into worker.js of each language. This
script puts the programs from workers/ in place of the last lines of a bundle, adds plugin.json and licenses/ and packs
it. The same input always gives the same bytes, so the numbers in PluginInfo.kt can be checked. It prints id, size, unpacked size, SHA-256.
"""
import hashlib, json, pathlib, re, sys, zipfile

here = pathlib.Path(__file__).parent
bundles, output = map(pathlib.Path, sys.argv[1:3])
MIN = '2.0.0'
# id: name, version, languages of Curlypad, license, source, names inside of the bundle
PLUGINS = {
    'js': ('JavaScript and TypeScript', '1.0.0', ['javascript.js', 'javascript', 'typescript'], 'MIT', 'https://github.com/justjake/quickjs-emscripten',
           {'newQuickJSWASMModuleFromVariant': 'Ti', 'newVariant': 'bi', 'variant': 'Pi', 'transform': 'tc'}),
    'sql': ('SQL (SQLite 3.55.0)', '1.0.0', ['sql'], 'Apache-2.0', 'https://github.com/sqlite/sqlite-wasm', {'init': 'on'}),
    'python': ('Python 3.14.2', '1.0.0', ['python'], 'MPL-2.0', 'https://github.com/pyodide/pyodide/tree/f37a18559ae11c5f371beb1c9462a13a663fc461', {}),
    'php': ('PHP 8.4.29', '1.0.0', ['php'], 'GPL-2.0-or-later', 'https://github.com/WordPress/wordpress-playground/tree/f608811275c6af9581a722069b05c0bfe49a7ff0',
            {'loadPHPRuntime': 'nn', 'PHP': 'mt', 'loader': 'fr'}),
    'lua': ('Lua 5.4', '1.0.0', ['lua'], 'MIT', 'https://github.com/ceifa/wasmoon', {'LuaFactory': 'Er.LuaFactory'}),
    'ruby': ('Ruby 3.4.13', '1.0.0', ['ruby'], 'MIT', 'https://github.com/ruby/ruby.wasm', {'DefaultRubyVM': 'Yt'}),
}


def without_ending(text):
    """The bundle without the function that served the messages and without its call at the end."""
    at = text.index('self.onmessage=async')
    begin = text.rindex('function ', 0, at)
    name = re.match(r'function ([\w$]+)', text[begin:])[1]
    depth, end = 0, text.index('{', begin)
    while True:
        depth += {'{': 1, '}': -1}.get(text[end], 0)
        end += 1
        if depth == 0:
            break
    text = text[:begin] + text[end:]
    call = text.rindex(name + '(async')
    notes = text.find('/*! Bundled license', call)
    return text[:call] + '\n', text[notes:] if notes > 0 else ''


def order(file):
    # Windows and Linux would each sort the files in their own way.
    return file.name.lower(), file.name


output.mkdir(parents=True, exist_ok=True)
for key, (name, version, languages, license, source, names) in PLUGINS.items():
    if key == 'python':
        start, notes = '', ''
    else:
        start, notes = without_ending((bundles / key / 'worker.js').read_text('utf-8'))
    renamed = ''.join(f'const {ours} = {theirs};\n' for ours, theirs in names.items() if ours != theirs)
    program = (here / 'workers' / 'common.js').read_text('utf-8') + (here / 'workers' / f'{key}.js').read_text('utf-8')
    # In a block, so nothing collides with the short names of the bundle.
    files = {'worker.js': (start + '{\n' + renamed + program + '}\n' + notes).encode()}
    files['plugin.json'] = json.dumps(dict(id=key, name=name, version=version, minCurlypadVersion=MIN, languages=languages,
                                           entry='worker.js', license=license, source=source), indent=2).encode()
    for file in sorted((bundles / key).iterdir(), key=order):
        if file.name != 'worker.js':
            files[file.name] = file.read_bytes()
    for file in sorted((here / 'licenses' / key).glob('*'), key=order):
        files['licenses/' + file.name] = file.read_bytes().replace(b'\r\n', b'\n')
    target = output / f'{key}-{version}.zip'
    with zipfile.ZipFile(target, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for path, data in files.items():
            entry = zipfile.ZipInfo(path, (2026, 12, 30, 0, 0, 0))
            # Python writes the kind of the computer here, then the hash would depend on it.
            entry.create_system = 0
            z.writestr(entry, data, zipfile.ZIP_DEFLATED, 9)
    data = target.read_bytes()
    print(f'{key} {len(data)} {sum(map(len, files.values()))} {hashlib.sha256(data).hexdigest()}')
