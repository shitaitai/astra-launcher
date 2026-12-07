import sys, zipfile, struct, os

# APK 内单个 STORED 条目可能 >2GB（内置整合包），Python 默认的 ZIP64 阈值是 2^31-1，
# 会强制 zip64，这里放到 32 位上限，保持普通的 ZIP32 头（Android/tools 都按 ZIP32 读）。
zipfile.ZIP64_LIMIT = (1 << 32) - 1

src, dst = sys.argv[1], sys.argv[2]
zin = zipfile.ZipFile(src, 'r')
zout = zipfile.ZipFile(dst, 'w', allowZip64=True)
ALIGN_EXTRA_ID = 0xD935

def strip_align(extra):
    out = b''
    i = 0
    while i + 4 <= len(extra):
        hid, hsz = struct.unpack('<HH', extra[i:i+4])
        if i + 4 + hsz > len(extra):
            break
        if hid != ALIGN_EXTRA_ID:
            out += extra[i:i+4+hsz]
        i += 4 + hsz
    return out

for info in zin.infolist():
    zi = zipfile.ZipInfo(info.filename, info.date_time)
    zi.compress_type = info.compress_type
    zi.external_attr = info.external_attr
    zi.internal_attr = info.internal_attr
    zi.create_system = info.create_system
    zi.comment = info.comment
    zi.flag_bits = info.flag_bits & ~0x08
    if info.compress_type == zipfile.ZIP_STORED:
        zi.file_size = info.file_size
        zi.compress_size = info.file_size
    base_extra = strip_align(info.extra)

    if info.compress_type == zipfile.ZIP_STORED:
        cur = zout.fp.tell()
        name_len = len(zi.filename.encode('utf-8'))
        data_off = cur + 30 + name_len + len(base_extra)
        pad = (-data_off) % 4
    else:
        pad = 0
    if pad and pad < 4:
        pad += 4
    if pad:
        base_extra = base_extra + struct.pack('<HH', ALIGN_EXTRA_ID, pad - 4) + b'\x00' * (pad - 4)
    zi.extra = base_extra

    with zin.open(info) as fsrc, zout.open(zi, 'w') as fdst:
        while True:
            buf = fsrc.read(1 << 20)
            if not buf:
                break
            fdst.write(buf)
zout.close()
zin.close()

zz = zipfile.ZipFile(dst, 'r')
bad = []
for i in zz.infolist():
    if i.compress_type == zipfile.ZIP_STORED:
        off = i.header_offset + 30 + len(i.filename.encode('utf-8')) + len(i.extra)
        if off % 4 != 0:
            bad.append((i.filename, off % 4))
arsc = [i for i in zz.infolist() if i.filename == 'resources.arsc']
print('stored_unaligned:', len(bad))
if arsc:
    a = arsc[0]
    print('arsc compress_type(stored=0):', a.compress_type, 'extra:', len(a.extra))
print('size:', os.path.getsize(dst))
