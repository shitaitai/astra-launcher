import sys, zipfile, os

src, dex, dst = sys.argv[1], sys.argv[2], sys.argv[3]
extra = sys.argv[4] if len(sys.argv) > 4 else "classes2.dex"

zin = zipfile.ZipFile(src, "r")
entries = zin.infolist()
skip = {extra}
zout = zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED, allowZip64=True)

for info in entries:
    if info.filename in skip:
        continue
    data = zin.read(info.filename)
    ni = zipfile.ZipInfo(info.filename, date_time=info.date_time)
    ni.compress_type = info.compress_type
    ni.external_attr = info.external_attr
    ni.internal_attr = info.internal_attr
    ni.create_system = info.create_system
    zout.writestr(ni, data)

with open(dex, "rb") as f:
    payload = f.read()
ni = zipfile.ZipInfo(extra, date_time=(2026, 11, 29, 0, 0, 0))
ni.compress_type = zipfile.ZIP_DEFLATED
ni.external_attr = 0o644 << 16
zout.writestr(ni, payload)
zout.close()
zin.close()

print("wrote", dst, os.path.getsize(dst), "bytes;", len(entries) + 1, "entries; dex", len(payload))
