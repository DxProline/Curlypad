import pathlib, sys, zipfile
d = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(sys.argv[2], 'w', zipfile.ZIP_STORED) as z:
    for f in sorted(d.glob('*.dll')):
        e = zipfile.ZipInfo(f.name, (2026, 12, 30, 0, 0, 0)); e.create_system = 0; z.writestr(e, f.read_bytes())
print(pathlib.Path(sys.argv[2]).stat().st_size)
