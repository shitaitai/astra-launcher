# 宣布无人罪 · 神秘复苏启动器

《边缘创世神 / 神秘复苏》安卓整合包的定制启动器（本仓库只放启动器壳、发布脚本与更新清单，**不包含游戏本体与 DLC 资源**）。

- 包名：`com.local.waylith.port`
- 当前版本：**9.3**（versionCode 96）
- 安装包显示名：**宣布无人罪**
- 分发文件名：`罪人舞步旋.apk`

## 装哪个

到 [Releases](../../releases/latest) 下最新那个 `astra-x.y.apk`，覆盖安装即可，配置与整合包不会丢（`Android/data/com.local.waylith.port/` 不动）。

## 更新是怎么走的

启动器里有两级更新源，任意一级能用就行：

1. **GitHub Releases（首选）**
   `GET https://api.github.com/repos/<owner>/<repo>/releases/latest`
   取 `tag_name` 当版本号比大小，取 `assets` 里第一个 `.apk` 当下载地址，`body` 直接当更新日志显示。
2. **仓库根 `version.json`（退路）**
   `https://raw.githubusercontent.com/<owner>/<repo>/main/version.json`
   字段：`version` / `apk`（或 `url`）/ `changelog`。Releases 挂了、API 被限流、或者只改了文案不想发版，走这条。

所以「发新版本」这件事只有一步：把 APK 传成 Release 资产，顺手把 `version.json` 改成同一版本号。启动器下次点「检查更新」就能读到版本、下载链接和更新日志。

> 国内网络直连 `api.github.com` 不一定通。连不上时启动器会退到 raw；再不行就把更新源换成镜像前缀的地址（比如 `https://ghproxy.net/https://raw.githubusercontent.com/.../version.json` 这种形式），逻辑上是同一个文件。

## 发版

```powershell
# 1. 先构建出 APK（另一个工程里做，本仓库不含构建链）
# 2. 带上更新日志发版
.\publish.ps1 -Apk 'D:\astra87\out\罪人舞步旋.apk' -Changelog @'
- 修：4~7 GB 整合包因文件名编码混用导不进
- 修：8 GB 机型内存上限顶到整机，被系统直接杀
'@
```

脚本会做四件事：读 `apktool.yml` 拿版本号 → 重写 `version.json` → 建 tag 和 Release 并上传 APK → 提交 `version.json`。

需要环境变量 `GH_TOKEN`（personal access token，勾 `repo` 权限）。

`version.json` 里还记了 `sha256` 和 `size`，方便校验下载完整性 —— 启动器目前只用 `version` / `apk` / `changelog`，其余字段是给人看的。

## 反馈问题

启动器内「兼容报告」页导出 zip 发到 Issues，里面有：机型与系统版本、内存与存储、模组清单、`Player.log` 尾部、崩溃栈、启动耗时。缺这几样基本没法定位。

## 许可

启动器壳与脚本：MIT，见 [LICENSE](LICENSE)。
RimWorld 及全部 DLC 的版权归 Ludeon Studios；本仓库不含任何游戏资源文件，请自备正版。