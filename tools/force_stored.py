"""按参考 APK 的压缩策略回填：参考里 STORED 的条目，输出里也 STORED。

apktool 重建会把 resources.arsc / 图标 / payload.zip 全部压成 deflate，
而 targetSdk 34 下 resources.arsc 必须未压缩，否则安装器直接拒包
（INSTALL_PARSE_FAILED_RESOURCES_ARSC_COMPRESSED）。
"""
import sys
import zipfile

src, ref, dst = sys.argv[1], sys.argv[2], sys.argv[3]

zr = zipfile.ZipFile(ref, "r")
must_stored = {i.filename for i in zr.infolist() if i.compress_type == 0}
must_stored.add("resources.arsc")

zin = zipfile.ZipFile(src, "r")
zout = zipfile.ZipFile(dst, "w", allowZip64=True)

n = 0
for i in zin.infolist():
    zi = zipfile.ZipInfo(i.filename, i.date_time)
    zi.compress_type = 0 if i.filename in must_stored else 8
    if zi.compress_type == 0:
        n += 1
    zi.external_attr = i.external_attr
    zi.internal_attr = i.internal_attr
    zi.create_system = i.create_system
    zi.comment = i.comment
    zi.flag_bits = i.flag_bits & ~0x08
    with zin.open(i) as fi, zout.open(zi, "w") as fo:
        while True:
            b = fi.read(1 << 22)
            if not b:
                break
            fo.write(b)
zout.close()
zin.close()
zr.close()
print("force_stored: stored entries =", n, "->", dst)
