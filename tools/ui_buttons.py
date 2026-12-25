# -*- coding: utf-8 -*-
"""从 uiautomator dump 里列出可点的按钮/条目及其中心坐标。"""
import sys
import xml.etree.ElementTree as ET

t = ET.parse(sys.argv[1]).getroot()
want = ("下载", "已装", "下载中", "搜")
for node in t.iter("node"):
    txt = (node.get("text") or "").strip()
    if txt in want:
        b = node.get("bounds")
        x1, y1, x2, y2 = (int(v) for v in b.replace("][", ",").strip("[]").split(","))
        print("%-6s center=(%d,%d) bounds=%s" % (txt, (x1 + x2) // 2, (y1 + y2) // 2, b))
