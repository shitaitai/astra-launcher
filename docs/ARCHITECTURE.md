# 架构

启动器不是把游戏包一层壳，而是**在移植版外面挂了一层"运营层"**：所有自定义逻辑集中在同一个 Java 包 `com.local.waylith.port`，编译成 `classes.dex` 后与游戏 dex 并存；游戏本体（smali）一行不改。

## 1. 组件与数据流

```
点图标
 └─ FoolGate（LAUNCHER 入口，全屏自绘闪屏 + 门禁）
     └─ AstraLauncherActivity（主页）
         ├─ PackImporter    整合包导入（assets/pack.zip → files/game）
         ├─ PayloadX        预解 .NET 运行时（assets/payload.zip → files/runtime）
         ├─ PatchCenter     静默拉补丁（签名校验 → PatchStore）
         ├─ AstraFeedback   发现中转站地址（hub.txt 三线）
         ├─ ModLibraryActivity / SavesActivity / CompatActivity / ModToolsActivity
         ├─ VersionCheck+Updater  检查更新（Releases → version.json）
         └─ MainActivity    原版游戏
```

外部只有三类地址，且都有多线回退：

| 用途 | 首选 | 回退 |
|---|---|---|
| 中转站地址 | `hub.txt`（jsDelivr） | raw → ghproxy → 内置常量 |
| 补丁索引 | jsDelivr 镜像 | raw → ghproxy → 自定义 mirror |
| APK 更新 | GitHub Releases API | `version.json`（raw / ghproxy） |

## 2. 代码分层

| 层 | 类 | 说明 |
|---|---|---|
| 入口 / 门禁 | `FoolGate` `Activation` `FoolMark` | 闪屏、授权判定、首启事实回填 |
| 主页 / 视觉 | `AstraLauncherActivity` `Astra7Ui` `P5` `HubUi` `HubView` `AstraHubActivity` `KeyLayout` `LegacySkin` `RgbLights` | 全部 Canvas 自绘，`P5` 是视觉基元库 |
| 整合包 | `PackImporter` `PayloadX` `TolerantZip` `PackZipRepair` `PackRecover` `AutoSetup` `PortSetup` `QuietFix` | 容错解包、运行时预解、断点与兜底修复 |
| 模组 / 排序 | `ModToolsActivity` `ModLibraryActivity` `ModFeed` `OrderSync` `OrderTools` `AstraSelfCheck` | 下载、清理、漂移检测与还原 |
| 存档 / 配置 | `SavesActivity` `SaveVault` `ConfigVault` `AstraFiles` `AstraShare` | 导出包、备份、FileProvider 分享 |
| 网络 / 诊断 | `Net` `AstraLog` `AstraFeedback` `CompatActivity` `CompatReport` `CoverCache` | UA 统一、报告打包、封面缓存 |
| 更新 / 补丁 | `VersionCheck` `Updater` `PatchCenter` `PatchStore` | 两级更新源；补丁验签与白名单 |
| 资源源 | `PacksFeed` `WorkshopStore` | 资源页 / 工坊数据 |
| 性能 | `MemoryCtl` | 内存上限与后台围栏 |

## 3. 磁盘布局（应用私有目录）

```
files/
├─ game/            游戏本体（反编译重建）+ Mods/ + Config/ + Saves/
├─ runtime/         .NET 运行时（来自 payload.zip）
├─ setup/           PortSetup.dll 等
├─ packs/           待导入的 pack.zip（导入成功即删）
├─ import/          解包中间目录
├─ astra_orders/    排序快照 ModsConfig.keep.xml
├─ astra_backups/   排序自动备份
└─ logs/            import.txt / astra_events.log
```

`Config/` 下的 `ModsConfig.xml.astra-bak` 是"本次写入前"的最后一份，用于排序被游戏改回时还原。

## 4. 四条设计取舍

1. **信任留在本地**：补丁用内置 RSA 公钥验签，版本用包管理器读，授权本地判定。服务端被攻破也塞不进代码——最坏是发不出新补丁。
2. **补丁是数据不是代码**：8 个白名单键 + 类型/范围 + 快照回滚。放弃"什么都能修"，换来"永远可回滚、永不被注入"。
3. **地址可换**：`hub.txt` 与补丁索引都走"配置下发 + 三线镜像"，换域名不需要发新版 App。
4. **容错优先**：整合包是用户自己攒的，编码混用、坏中央目录是常态，`TolerantZip` 先按 UTF-8、再按 GBK、最后本地头扫描，宁可慢也不整包失败。

## 5. 扩展点

| 想做的事 | 改哪里 |
|---|---|
| 换视觉风格 | `P5`（基元）→ `Astra7Ui` / `HubView`（版面） |
| 加主页入口 | `AstraLauncherActivity` 的 chips 表 + `ModToolsActivity.inject()` |
| 加补丁参数 | `PatchStore.KEYS` + `validate()` + 服务端 `KEY_SPEC`（三处必须同步） |
| 换授权方式 | `Activation`（唯一耦合点） |
| 换更新源 | `Updater` 的两个地址常量 + `version.json` |

## 6. 版本号的三处一致

`apktool.yml` 的 `versionCode/versionName` → `version.json` → Release tag。任何一处落后都会让"检查更新"给出错误结论。
