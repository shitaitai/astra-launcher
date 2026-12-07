import os, sys, zipfile, time

SRC = sys.argv[1]
DST = sys.argv[2]
TOP = sys.argv[3]
SKIP_TOP = set(x for x in (sys.argv[4] if len(sys.argv) > 4 else '').split(',') if x)
SKIP_REL = set(x.replace('\\', '/').strip('/') for x in (sys.argv[5] if len(sys.argv) > 5 else '').split(';') if x.strip())
SKIP_EXT = set(x.lower() for x in (sys.argv[6] if len(sys.argv) > 6 else '').split(',') if x)

t0 = time.time()
n = 0
raw = 0
with zipfile.ZipFile(DST, 'w', zipfile.ZIP_DEFLATED, allowZip64=True, compresslevel=6) as z:
    for root, dirs, files in os.walk(SRC):
        rel = os.path.relpath(root, SRC)
        relposix = '' if rel == '.' else rel.replace('\\', '/')
        if relposix == '':
            dirs[:] = [d for d in dirs if d not in SKIP_TOP]
        # 剪掉被排除的相对路径
        keep = []
        for d in dirs:
            cand = (relposix + '/' + d).strip('/')
            if cand in SKIP_REL:
                continue
            keep.append(d)
        dirs[:] = keep
        relbase = TOP if relposix == '' else TOP + '/' + relposix
        for f in files:
            if os.path.splitext(f)[1].lower() in SKIP_EXT:
                continue
            p = os.path.join(root, f)
            try:
                st = os.stat(p)
            except OSError:
                continue
            arc = (relbase + '/' + f).replace('\\', '/')
            zi = zipfile.ZipInfo(arc, date_time=time.localtime(st.st_mtime)[:6])
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = (0o644 & 0xFFFF) << 16
            try:
                with open(p, 'rb') as fi, z.open(zi, 'w') as fo:
                    while True:
                        b = fi.read(1 << 20)
                        if not b:
                            break
                        fo.write(b)
            except (OSError, PermissionError):
                continue
            n += 1
            raw += st.st_size
            if n % 5000 == 0:
                print("files=%d raw=%.2fGB out=%.2fGB t=%.0fs" % (n, raw/2**30, os.path.getsize(DST)/2**30, time.time()-t0), flush=True)

print("DONE files=%d raw=%.2fGB zip=%.2fGB 用时%.0fs" % (n, raw/2**30, os.path.getsize(DST)/2**30, time.time()-t0), flush=True)