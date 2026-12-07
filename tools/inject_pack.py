import os
import sys
import time
import zipfile

# 用法: inject_pack.py <src_apk> <pack来源> <dst_apk>
#   pack来源 可以是带 assets/pack.zip 的 APK，也可以直接是 pack.zip 文件本身
src_apk = sys.argv[1]
pack_src = sys.argv[2]
dst_apk = sys.argv[3]

PACK = "assets/pack.zip"

if pack_src.lower().endswith(".zip") and not pack_src.lower().endswith(".apk"):
    pack_size = os.path.getsize(pack_src)
    pack_dt = time.localtime(os.path.getmtime(pack_src))[:6]
    pack_attr = (0o644 & 0xFFFF) << 16
    pack_open = lambda: open(pack_src, "rb")
    pack_close = lambda f: f.close()
    pack_system = 0
    print("pack.zip 直接来自文件:", pack_src, pack_size, "bytes")
else:
    zp = zipfile.ZipFile(pack_src, "r")
    info = zp.getinfo(PACK)
    pack_size = info.file_size
    pack_dt = info.date_time
    pack_attr = info.external_attr
    pack_system = info.create_system
    pack_open = lambda: zp.open(info)
    pack_close = lambda f: None
    print("pack.zip", pack_size, "bytes,", "stored" if info.compress_type == 0 else "deflated")

zin = zipfile.ZipFile(src_apk, "r")
zout = zipfile.ZipFile(dst_apk, "w", zipfile.ZIP_DEFLATED, allowZip64=True)

for i in zin.infolist():
    if i.filename == PACK:
        continue
    ni = zipfile.ZipInfo(i.filename, date_time=i.date_time)
    ni.compress_type = i.compress_type
    ni.external_attr = i.external_attr
    ni.internal_attr = i.internal_attr
    ni.create_system = i.create_system
    with zin.open(i) as fi, zout.open(ni, "w") as fo:
        while True:
            b = fi.read(1 << 22)
            if not b:
                break
            fo.write(b)

ni = zipfile.ZipInfo(PACK, date_time=pack_dt)
ni.compress_type = zipfile.ZIP_STORED
ni.file_size = pack_size
ni.external_attr = pack_attr
ni.create_system = pack_system
fi = pack_open()
with fi, zout.open(ni, "w") as fo:
    n = 0
    while True:
        b = fi.read(1 << 22)
        if not b:
            break
        fo.write(b)
        n += len(b)
    pack_close(fi)
    print("copied pack.zip", n, "bytes")

zout.close()
zin.close()
print("wrote", dst_apk, os.path.getsize(dst_apk))