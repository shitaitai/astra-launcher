# -*- coding: utf-8 -*-
"""把 RimSort 的 steamDB.json 压成启动器可直接装进 APK 的工坊索引。
每行： id|名称|packageId|适配版本(逗号分隔)
"""
import json, gzip, io, os, sys

SRC = r"D:\astra87\ref\wsdb\steamDB.json"
OUT = sys.argv[1] if len(sys.argv) > 1 else r"D:\astra87\assets\ws_index.txt.gz"

d = json.load(open(SRC, encoding="utf-8"))
db = d["database"]

rows = {}
for wid, v in db.items():
    if not isinstance(v, dict):
        continue
    if not wid.isdigit() or len(wid) < 6:
        continue
    name = (v.get("name") or v.get("steamName") or "").strip()
    if not name:
        continue
    name = name.replace("|", "/").replace("\r", " ").replace("\n", " ")
    pkg = (v.get("packageId") or "").strip().replace("|", "/")
    vers = [x for x in (v.get("gameVersions") or []) if isinstance(x, str)]
    # 只留大版本，去掉 1.4.1234 这种
    keep = []
    for x in vers:
        x = x.strip()
        if len(x) <= 4 and x not in keep:
            keep.append(x)
    rows[wid] = (name, pkg, ",".join(keep))

lines = ["%s|%s|%s|%s" % (k, v[0], v[1], v[2]) for k, v in rows.items()]
lines.sort(key=lambda s: s.split("|", 2)[1].lower())

os.makedirs(os.path.dirname(OUT), exist_ok=True)
raw = ("\n".join(lines) + "\n").encode("utf-8")
with gzip.open(OUT, "wb", compresslevel=9) as f:
    f.write(raw)
print("entries=%d raw=%.1fMB gz=%.1fMB -> %s" % (
    len(lines), len(raw) / 1048576.0, os.path.getsize(OUT) / 1048576.0, OUT))
