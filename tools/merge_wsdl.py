# -*- coding: utf-8 -*-
"""
把 top.apricityx.workshop（创意工坊下载器）整包并进 Astra 启动器 apktool 项目。

做法（不用任何第三方合并器，纯 apktool 工程级合并）：
  1) 复制我们的工程到 v26proj7_wsdl
  2) 我们的图标改名 astra_ic_launcher*，把 @mipmap/ic_launcher 让给它
  3) 它的 res 整体搬进来（resource ID 全部照它 public.xml 原样保留，不重映射）
  4) public.xml 合并：它的 273 条原样 + 我们的图标接到它 mipmap 类型后面
  5) 它的 smali 整棵搬进 smali_classes3（同名类按 .class 描述符去重）
  6) manifest 合并：权限/Activity/Service/Provider/Receiver 原样搬，Application 保持我们的
"""

import os
import re
import shutil
import sys

SRC = r"D:\astra87\v26proj7"
REF = r"D:\astra87\ref\wsdl"
DST = r"D:\astra87\v26proj7_wsdl"

IGNORE = shutil.ignore_patterns("build", "classes", "dex87", "classes_all.jar", "*.log")


def reset_dst():
    if os.path.isdir(DST):
        shutil.rmtree(DST)
    shutil.copytree(SRC, DST, ignore=IGNORE)
    print("[1] 工程已复制 ->", DST)


def rename_our_icons():
    res = os.path.join(DST, "res")
    n = 0
    for root, _, files in os.walk(res):
        for fn in files:
            if not fn.startswith("ic_launcher"):
                continue
            new = "astra_" + fn
            os.rename(os.path.join(root, fn), os.path.join(root, new))
            n += 1
    # anydpi 里对 @mipmap/ic_launcher_* 的引用
    for root, _, files in os.walk(res):
        for fn in files:
            if not fn.endswith(".xml"):
                continue
            p = os.path.join(root, fn)
            s = open(p, encoding="utf-8").read()
            s2 = s.replace("@mipmap/ic_launcher", "@mipmap/astra_ic_launcher")
            if s2 != s:
                open(p, "w", encoding="utf-8").write(s2)
    # manifest 指向
    mp = os.path.join(DST, "AndroidManifest.xml")
    s = open(mp, encoding="utf-8").read()
    s = s.replace('@mipmap/ic_launcher"', '@mipmap/astra_ic_launcher"')
    open(mp, "w", encoding="utf-8").write(s)
    print("[2] 我们的图标改名 %d 个，manifest 改指 astra_ic_launcher" % n)


def parse_public(path):
    out = []
    for line in open(path, encoding="utf-8"):
        m = re.search(r'<public type="([^"]+)" name="([^"]+)" id="0x([0-9a-fA-F]+)"', line)
        if m:
            out.append((m.group(1), m.group(2), int(m.group(3), 16)))
    return out


def merge_res():
    ref_res = os.path.join(REF, "res")
    dst_res = os.path.join(DST, "res")
    copied = 0
    clash = []
    for root, _, files in os.walk(ref_res):
        rel = os.path.relpath(root, ref_res)
        for fn in files:
            if rel == "values" and fn == "public.xml":
                continue
            tgt_dir = os.path.join(dst_res, rel)
            os.makedirs(tgt_dir, exist_ok=True)
            tgt = os.path.join(tgt_dir, fn)
            if os.path.exists(tgt):
                clash.append(os.path.join(rel, fn))
                continue
            shutil.copy2(os.path.join(root, fn), tgt)
            copied += 1
    print("[3] 它的 res 搬入 %d 个文件，同名冲突 %d 个 %s" % (copied, len(clash), clash[:5]))
    return clash


def merge_public():
    ref_entries = parse_public(os.path.join(REF, "res", "values", "public.xml"))
    # 它 mipmap 类型里用到的最大序号
    mip = [i for (t, n, i) in ref_entries if t == "mipmap"]
    base_type = (mip[0] >> 16) & 0xFF if mip else 0x04
    used = {i for (_, _, i) in ref_entries}
    next_idx = (max([i & 0xFFFF for i in mip]) + 1) if mip else 0

    res = os.path.join(DST, "res")
    ours = sorted({("mipmap", fn.rsplit(".", 1)[0])
                   for root, _, files in os.walk(res) for fn in files
                   if fn.startswith("astra_")})
    entries = list(ref_entries)
    for t, name in ours:
        while True:
            cand = (0x7F << 24) | (base_type << 16) | next_idx
            next_idx += 1
            if cand not in used:
                break
        used.add(cand)
        entries.append((t, name, cand))

    body = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
    for t, n, i in sorted(entries, key=lambda x: x[2]):
        body.append('    <public type="%s" name="%s" id="0x%08x" />' % (t, n, i))
    body.append("</resources>")
    open(os.path.join(res, "values", "public.xml"), "w", encoding="utf-8").write("\n".join(body))
    print("[4] public.xml 合并：它 %d 条 + 我们 %d 条" % (len(ref_entries), len(ours)))


def class_desc(path):
    with open(path, encoding="utf-8", errors="ignore") as f:
        for _ in range(20):
            line = f.readline()
            if line.startswith(".class "):
                return line.split()[-1]
    return None


def merge_smali():
    have = {}
    for d in ("smali", "smali_classes2"):
        for root, _, files in os.walk(os.path.join(DST, d)):
            for fn in files:
                if fn.endswith(".smali"):
                    desc = class_desc(os.path.join(root, fn))
                    if desc:
                        have[desc] = os.path.join(d, os.path.relpath(os.path.join(root, fn), os.path.join(DST, d)))
    out_dir = os.path.join(DST, "smali_classes3")
    copied = 0
    dup = 0
    for root, _, files in os.walk(os.path.join(REF, "smali")):
        rel = os.path.relpath(root, os.path.join(REF, "smali"))
        for fn in files:
            if not fn.endswith(".smali"):
                continue
            src = os.path.join(root, fn)
            desc = class_desc(src)
            if desc and desc in have:
                dup += 1
                continue
            tgt_dir = os.path.join(out_dir, rel) if rel != "." else out_dir
            os.makedirs(tgt_dir, exist_ok=True)
            shutil.copy2(src, os.path.join(tgt_dir, fn))
            copied += 1
    print("[5] 它的 smali 搬入 %d 个（与我们重名跳过 %d 个）" % (copied, dup))

    # 5.5) 原生库与 assets：它下 Steam chunk 用 zstd（libzstd-jni），Compose 用 androidx.graphics.path。
    #      只搬我们缺的，别覆盖我们在用的 .so。
    libs = 0
    for root, _, files in os.walk(os.path.join(REF, "lib")):
        rel = os.path.relpath(root, os.path.join(REF, "lib"))
        for fn in files:
            if not fn.endswith(".so"):
                continue
            tgt_dir = os.path.join(DST, "lib", rel)
            tgt = os.path.join(tgt_dir, fn)
            if os.path.exists(tgt):
                continue
            os.makedirs(tgt_dir, exist_ok=True)
            shutil.copy2(os.path.join(root, fn), tgt)
            libs += 1
    print("[5.5] 原生库补入 %d 个" % libs)

    assets = 0
    for fn in ("PublicSuffixDatabase.list",):
        src = os.path.join(REF, "assets", fn)
        tgt = os.path.join(DST, "assets", fn)
        if os.path.isfile(src) and not os.path.exists(tgt):
            os.makedirs(os.path.join(DST, "assets"), exist_ok=True)
            shutil.copy2(src, tgt)
            assets += 1
    print("[5.6] assets 补入 %d 个" % assets)

    # 5.7) 我们自己的 assets（工坊索引 ws_index.txt.gz 等）
    our_assets = 0
    ours_dir = os.path.join(SRC, "assets")
    if os.path.isdir(ours_dir):
        for root, _, files in os.walk(ours_dir):
            rel = os.path.relpath(root, ours_dir)
            for fn in files:
                tgt_dir = os.path.join(DST, "assets", rel) if rel != "." else os.path.join(DST, "assets")
                os.makedirs(tgt_dir, exist_ok=True)
                shutil.copy2(os.path.join(root, fn), os.path.join(tgt_dir, fn))
                our_assets += 1
    print("[5.7] 自带 assets 补入 %d 个" % our_assets)


PERMS = [
    'android.permission.POST_NOTIFICATIONS',
]
WS_EXTRAS = """        <activity android:configChanges="density|fontScale|keyboard|keyboardHidden|layoutDirection|locale|orientation|screenLayout|screenSize|smallestScreenSize|touchscreen|uiMode" android:exported="true" android:launchMode="singleTop" android:name="top.apricityx.workshop.MainActivity" android:theme="@style/Theme.SteamWorkshopDemo">
            <intent-filter>
                <action android:name="top.apricityx.workshop.action.DOWNLOAD"/>
                <category android:name="android.intent.category.DEFAULT"/>
            </intent-filter>
            <intent-filter>
                <action android:name="top.apricityx.workshop.action.OPEN_DOWNLOAD_CENTER"/>
                <category android:name="android.intent.category.DEFAULT"/>
            </intent-filter>
        </activity>
        <provider android:authorities="com.local.waylith.port.fileprovider" android:exported="false" android:grantUriPermissions="true" android:name="androidx.core.content.FileProvider">
            <meta-data android:name="android.support.FILE_PROVIDER_PATHS" android:resource="@xml/workshop_file_paths"/>
        </provider>
        <service android:enabled="true" android:exported="false" android:foregroundServiceType="dataSync" android:name="top.apricityx.workshop.DownloadForegroundService" android:stopWithTask="false"/>
        <uses-library android:name="androidx.window.extensions" android:required="false"/>
        <uses-library android:name="androidx.window.sidecar" android:required="false"/>
        <provider android:authorities="com.local.waylith.port.wsdlstartup" android:exported="false" android:name="androidx.startup.InitializationProvider">
            <meta-data android:name="androidx.emoji2.text.EmojiCompatInitializer" android:value="androidx.startup"/>
            <meta-data android:name="androidx.lifecycle.ProcessLifecycleInitializer" android:value="androidx.startup"/>
            <meta-data android:name="okhttp3.internal.platform.PlatformInitializer" android:value="androidx.startup"/>
            <meta-data android:name="androidx.profileinstaller.ProfileInstallerInitializer" android:value="androidx.startup"/>
        </provider>
"""


def merge_manifest():
    p = os.path.join(DST, "AndroidManifest.xml")
    s = open(p, encoding="utf-8").read()
    if "top.apricityx.workshop.MainActivity" in s:
        print("[6] manifest 已含工坊下载器，跳过")
        return
    for perm in PERMS:
        if perm not in s:
            s = s.replace("<application", '<uses-permission android:name="%s"/>\n    <application' % perm, 1)
    # 它自定义的 signature 权限
    # 它自定义的 signature 权限不要搬：机器上原版 App 已装时会 DUPLICATE_PERMISSION 装不上
    s = s.replace("<application", "    <application", 1)
    s = s.replace("</application>", WS_EXTRAS + "    </application>")
    open(p, "w", encoding="utf-8").write(s)
    print("[6] manifest 合并完成")


if __name__ == "__main__":
    reset_dst()
    rename_our_icons()
    merge_res()
    merge_public()
    merge_smali()
    merge_manifest()
    print("DONE ->", DST)
