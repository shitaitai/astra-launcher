# tools

通用 APK 拼装脚本，都是纯 Python 标准库（`zipfile` + `struct`），不依赖 apktool 的 Python 绑定。

| 脚本 | 用法 | 作用 |
|---|---|---|
| `repack.py` | `repack.py <base.apk> <classes.dex> <out.apk>` | 把自研 dex 以 `classes.dex` 名合并进 apktool 重建的 APK |
| `force_stored.py` | `force_stored.py <in.apk> <原始base.apk> <out.apk>` | 按原包还原每个条目的压缩策略（apktool 重建会统一重压） |
| `inject_pack.py` | `inject_pack.py <in.apk> <pack.zip 或 含pack的apk> <out.apk>` | 注入 `assets/pack.zip`，强制 **STORED** |
| `align.py` | `align.py <in.apk> <out.apk>` | zip 条目 4 字节对齐（`apksigner` 更快、安装更稳） |
| `build_pack_zip.py` | `build_pack_zip.py <源目录> <输出zip> [zip内顶层目录] [额外排除的扩展名...]` | 把整合包目录打成 zip（默认排除 `.pdb` 等） |

执行顺序：`repack` → `force_stored` → `inject_pack` → `align` → `apksigner`，**顺序不能换**（注入包必须在对齐之前，否则对齐会破坏 STORED 布局）。

> `patch_payload.py`（构建期把 `payload.zip → game/PortMobile.dll` 的版本常量做成等长替换）属于维护者的内部工具，不在此仓库；它会直接改游戏底座文件，误用会把用户的包改坏。
