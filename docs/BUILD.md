# 构建

仓库只包含**启动器 Java 层**。要得到可安装的 APK，还需要一份你自己合法持有的移植版 base APK（提供游戏 smali、资源、`assets/payload.zip`）。本仓库不含任何游戏资源。

## 1. 环境

| 项 | 版本 / 说明 |
|---|---|
| JDK | 11（`javac` 用 `-source 8 -target 8`） |
| Android SDK | build-tools **34.0.0**、platforms **android-34** |
| apktool | 2.9.3（`apktool.jar`） |
| Python | 3.10+（打包脚本） |
| 签名 | 自己的 keystore（`apksigner`，v1+v2 都开） |

把 `javac`、`d8`、`apksigner` 放进 `PATH`，或全程用绝对路径。

## 2. 只做编译检查（几秒）

```powershell
javac -encoding UTF-8 -nowarn -source 8 -target 8 `
  -bootclasspath <SDK>\platforms\android-34\android.jar `
  -classpath   <SDK>\platforms\android-34\android.jar `
  -d out src\com\local\waylith\port\*.java
```

能过就说明 45 个类的接口自洽，再去跑完整打包（省掉几分钟）。

## 3. 完整打包（7 步）

```powershell
# 1) Java → class
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath $AJ -classpath $AJ -d classes src\...\*.java

# 2) class → dex
java -cp <build-tools>\lib\d8.jar com.android.tools.r8.D8 --lib $AJ --min-api 26 --release --output dex (classes\*.class)

# 3) apktool 重建 base（必须给 frame-path，否则框架资源会重复下载/失败）
java -Xmx4g -jar apktool.jar b <反编译工程> -o base.apk --frame-path <框架目录>

# 4) 合并 dex
python tools\repack.py base.apk dex\classes.dex merged.apk

# 4.5) 还原原包的压缩策略（否则签名后体积暴涨、甚至装不上）
python tools\force_stored.py merged.apk <原始 base.apk> merged2.apk

# 5) 注入内置包（可选；pack.zip 必须 STORED）
python tools\inject_pack.py merged2.apk <pack.zip 或 含 pack 的 apk> withpack.apk

# 6) 4 字节对齐
python tools\align.py withpack.apk aligned.apk

# 7) 签名 + 校验
apksigner sign --ks my.keystore --ks-key-alias <alias> --v1-signing-enabled true --v2-signing-enabled true --out signed.apk aligned.apk
apksigner verify signed.apk
```

> 步骤 4/4.5/5/6 的脚本是通用 zip/apk 处理，按你的目录调整参数即可；核心是**顺序与两个不变量**：合并 dex 在重建之后、注入包在对齐之前。

## 4. 两个不变量（踩过的坑）

1. **`assets/pack.zip` 必须 ZIP_STORED（不压缩）**。deflate 过的 3 GB 条目在部分机型上解包会 OOM/校验失败，而且 APK 体积不会变小（zip 里已是压缩内容）。
2. **其它条目的压缩策略要和原包一致**（`force_stored.py`）。apktool 重建会统一重压，导致签名后体积异常、安装器报 `INSTALL_PARSE_FAILED`。

## 5. 体积红线

ZIP32 单条目上限与整包上限都在 **4 GiB** 量级，且安装需要 **2× 空间**。实测 3.52 GiB 可构建、可签名、可安装、可首启；建议上限 **3.6 GiB**。

## 6. 版本号

改反编译工程的 `apktool.yml`：

```yaml
versionInfo:
  versionCode: 105
  versionName: 10.3
```

同时更新 `version.json` 与 Release tag，三处不一致会让"检查更新"判断错误。

## 7. 常见失败

| 现象 | 原因 | 处理 |
|---|---|---|
| `apktool b` 报框架资源错 | 没给 `--frame-path` | 固定一个框架目录，先 `apktool if framework-res.apk` |
| 体积暴涨 / 装不上 | 压缩策略被重写 | 跑步骤 4.5 |
| 装完启动黑屏 | `payload.zip` 没解出 `runtime/` | 确认 `PayloadX.ensure()` 在进游戏前执行 |
| `INSTALL_FAILED_INSUFFICIENT_STORAGE` | 真机空间不足 | 清 `/data/local/tmp/*.apk`，预留 2× 空间 |
| 覆盖安装失败、签名冲突 | 换了 keystore | 卸载重装（先导出存档） |
