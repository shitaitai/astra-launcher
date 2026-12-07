# Astra Launcher · 边缘创世神

面向 **RimWorld 安卓移植版（Waylith port）** 的整合包启动器：一键导入整合包、模组库与排序比对、存档独立管理、兼容诊断、声明式参数补丁、自动更新。

作者 / 维护：**ZOGOS**（社区 ID，GitHub `shitaitai`）　·　包名 `com.local.waylith.port`　·　当前版本 **v10.2b**（versionCode 104）

<p>
  <a href="../../releases/latest"><img alt="release" src="https://img.shields.io/github/v/release/shitaitai/astra-launcher?label=release&color=8b5cf6"></a>
  <img alt="platform" src="https://img.shields.io/badge/Android-8.0%2B-3ddc84">
  <a href="LICENSE"><img alt="license" src="https://img.shields.io/badge/license-MIT-blue"></a>
  <img alt="size" src="https://img.shields.io/badge/apk-~66MB-9ca3af">
</p>

> 本仓库**只放启动器自身的代码与发布管线**：不含游戏本体、DLC、整合包资源，也不含签名证书与私钥。

---

## 它解决什么问题

RimWorld 安卓移植版的整合包通常是 3~7 GB 的 zip：解包慢、模组排序会被游戏改回去、坏了只能整包重下、出问题没法描述清楚。这个启动器把这些事都收进一个壳里：

| 能力 | 做法 |
|---|---|
| 整合包导入 | 宽容 zip 读取（容忍编码混用 / 坏中央目录），边解边报进度，失败可重试 |
| 模组库 | 从自建中转站拉列表，直接下到 `game/Mods`；按占用空间排序清理 |
| 排序保护 | 快照 + 漂移检测 + 一键还原；自检不会把本体 / DLC 当"不存在的模组"剔掉 |
| 存档 | 独立页：列表、单档发送、删除二次确认、整包导出 / 导入 |
| 兼容诊断 | 一键打包机型 / 内存 / 存储 / 模组清单 / `Player.log` 尾部 / 崩溃栈，交给 AI 诊断台 |
| 补丁 | 不是热更代码，而是**签名过的参数集**（8 个白名单键），可灰度、可回滚 |
| 更新 | GitHub Releases 优先，`version.json` 兜底；国内可走 jsDelivr / ghproxy 镜像 |

## 截图

| 主页 | 模组管理 | 更新包 |
|---|---|---|
| ![home](docs/screenshots/home.png) | ![mods](docs/screenshots/mods.png) | ![update](docs/screenshots/update.png) |

## 安装 / 更新

到 [Releases](../../releases/latest) 下最新的 `astra-<版本>.apk` 覆盖安装即可。**签名一致**才会保留数据；换过签名只能卸载重装（存档在 `Android/data/com.local.waylith.port/files/`，卸载会一起删，先导出）。

- v10.2b 起安装包**不再内置整合包**（约 66 MB），包从「资源」页自选导入；
- 装过内置包版本的机器，配置、排序、存档一律不动（检测不到内置包就是空操作）。

## 从源码构建

`src/` 是启动器自研的 Java 层（45 个类，全部同包），编译产物是 `classes.dex`，合并进**你自己合法持有的**移植版 base APK 后重签名。完整步骤见 [docs/BUILD.md](docs/BUILD.md)。

```powershell
# 只做编译检查（需要 android-34 的 android.jar）
javac -encoding UTF-8 -nowarn -source 8 -target 8 `
  -bootclasspath android.jar -classpath android.jar -d out src\com\local\waylith\port\*.java
```

> `Activation.java` 在仓库里是**社区版实现**：只有 30 天本地体验，不含发行版的永久码校验。想接自己的授权，改这一个文件即可，其余 44 个类不依赖授权细节。

## 目录结构

```
src/com/local/waylith/port/   启动器 Java 层（45 类）
docs/ARCHITECTURE.md          模块地图、启动链、数据流
docs/BUILD.md                 构建与签名（含 apktool / STORED / 对齐的坑）
docs/PATCH-SPEC.md            补丁协议（索引字段、白名单、验签、回滚）
docs/OPEN-SOURCE.md           开源范围：开放了什么、保留了什么、为什么
tools/                        通用 APK 拼装脚本（dex 合并 / 压缩策略 / 注入 / 对齐）
patches/                      补丁索引与已发布补丁（公开契约的一部分）
version.json                  更新清单（Releases 的兜底通道）
hub.txt                       中转站地址下发
publish.ps1                   发版脚本（建 tag、传资产、改 version.json）
```

## 数据契约

**`version.json`**（更新兜底通道；客户端优先读 GitHub Releases）

```json
{ "version": "10.2b", "versionCode": 104,
  "apk": "https://github.com/.../releases/download/v10.2b/astra-10.2b.apk",
  "size": 65960891, "sha256": "…", "date": "2026-12-07", "changelog": "10.2b\n· …" }
```

**`patches/index.json`**：`schema` / `keyId` / `patches[]`，每条含 `id` `file` `sha256` `sig` `minVc` `maxVc` `rollout` `title` `created`。客户端先校验 `keyId`，再校验 `sha256` 与 RSA 签名，最后过 8 键白名单——任何一步不过就整份丢弃。详见 [docs/PATCH-SPEC.md](docs/PATCH-SPEC.md)。

## 反馈

- 崩溃 / 装不上 / 模组冲突：用 App 内「兼容报告」导出 zip，按模板提 [Issue](../../issues/new/choose)，**别只写"打不开"**；
- 安全相关：见 [SECURITY.md](SECURITY.md)，不要开公开 Issue。

## 授权与免责

- 启动器代码：**MIT**，见 [LICENSE](LICENSE)，版权归 **ZOGOS**。
- RimWorld 及全部 DLC 版权归 **Ludeon Studios**；Waylith 移植层的权利归其作者。本仓库**不含**任何游戏资源，请自备正版。
- 本项目与 Ludeon Studios、Waylith 均无隶属关系。因使用第三方整合包产生的问题由整合包提供者负责。
