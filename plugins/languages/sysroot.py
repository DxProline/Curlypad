# python -I sysroot.py <wasi-sysroot-34> <clang resources> <bits> <out>: only what a program for wasip1 with exceptions needs, always the same bytes
import tarfile, pathlib, sys, io, re
s, res, bits, out = map(pathlib.Path, sys.argv[1:5])
explain = pathlib.Path(sys.argv[5])
files = {}
for base, to, keep in ((s/'include/wasm32-wasip1', 'include/wasm32-wasip1', lambda p: not re.match(r'noeh/|eh/mach-o|eh/c\+\+/v1/__cxx03/', p) and not p.endswith('.modulemap')),
                       (s/'lib/wasm32-wasip1', 'lib/wasm32-wasip1', lambda p: not re.match(r'noeh/|llvm-lto/|eh/llvm-lto/', p) and not p.endswith(('.so', '.json', '.imports')) and 'printscan' not in p and 'libc++experimental' not in p and 'reactor' not in p and p != 'crt1.o'),
                       (res, 'res', lambda p: True)):
    for f in base.rglob('*'):
        p = f.relative_to(base).as_posix()
        if f.is_file() and keep(p): files[f'{to}/{p}'] = f.read_bytes()
files['include/wasm32-wasip1/eh/c++/v1/bits/stdc++.h'] = (bits/'stdc++.h').read_bytes()
files['lib/wasm32-wasip1/explain.o'] = explain.read_bytes()
with tarfile.open(out, 'w', format=tarfile.USTAR_FORMAT) as t:
    for n in sorted(files):
        i = tarfile.TarInfo(n); i.size = len(files[n]); i.mode = 0o644; t.addfile(i, io.BytesIO(files[n]))
top = {}
for n, b in files.items(): top['/'.join(n.split('/')[:4])] = top.get('/'.join(n.split('/')[:4]), 0) + len(b)
print(len(files), out.stat().st_size, sorted(top.items(), key=lambda x: -x[1])[:14])
