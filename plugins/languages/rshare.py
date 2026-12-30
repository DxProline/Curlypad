# The time zones and other shared files of R from the images of webR as one JSON list and one block: [4 bytes length][list][data]
import gzip, json, pathlib, struct, sys
root, out = map(pathlib.Path, sys.argv[1:3]); files, data = [], b''
for image, to in (('usr/lib/R/share', '/usr/lib/R/share'), ('usr/lib/R/library/grDevices/afm', '/usr/lib/R/library/grDevices/afm')):
    if image.endswith('afm'): continue
    block = gzip.decompress((root / (image + '.data.gz')).read_bytes()); meta = json.loads((root / (image + '.js.metadata')).read_text())
    for f in meta['files']:
        name = f['filename']
        if '/zoneinfo/' not in name: continue
        files.append([to + name, len(data), f['end'] - f['start']]); data += block[f['start']:f['end']]
head = json.dumps(files).encode(); out.write_bytes(struct.pack('<I', len(head)) + head + data); print(len(files), len(data), files[:2])
