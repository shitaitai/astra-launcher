# 补丁协议（v1）

补丁**不是热更新代码**，是"签名过的参数集"。设计目标：作者能远程修一类兼容问题，但即使分发链路被打穿，也塞不进可执行代码、改不了文件路径。

## 1. 索引：`patches/index.json`

```json
{
  "schema": 1,
  "keyId": "astra-1",
  "issued": "2026-12-06T02:19:12Z",
  "patches": [
    {
      "id": "p261206-abae",
      "file": "p261206-abae.json",
      "sha256": "<补丁文件字节的 sha256，小写 hex>",
      "sig": "<对补丁文件字节做 SHA256withRSA 的签名，Base64>",
      "minVc": 97,
      "maxVc": 97,
      "rollout": 100,
      "title": "开启压缩包宽容读取",
      "created": "2026-12-06T02:19:12Z"
    }
  ]
}
```

| 字段 | 约束 |
|---|---|
| `keyId` | 客户端内置 `KEY_ID` 必须与之一致，否则整份索引跳过（换密钥的软着陆） |
| `sha256` | 对**补丁文件**（不是索引）取 sha256 |
| `sig` | 对补丁文件字节签名；Base64，无换行 |
| `minVc`/`maxVc` | 闭区间，按 `versionCode` 过滤 |
| `rollout` | 0–100，按 `hash(deviceId) % 100 < rollout` 灰度，同一设备恒定 |

## 2. 补丁体

```json
{
  "title": "开启压缩包宽容读取",
  "reason": "部分 4~7 GB 包文件名编码混用，严格解析会 MALFORMED",
  "confidence": 0.82,
  "ops": [
    { "op": "set",       "key": "zip.tolerantAscii", "value": true },
    { "op": "addRule",   "key": "zip.eagerScan",     "value": "*.zip" },
    { "op": "addExclude","key": "dlc.excludeDirs",   "value": "Odyssey" },
    { "op": "setUrl",    "key": "feed.mirror",       "value": "https://cdn.jsdelivr.net/gh/..." }
  ]
}
```

四类操作：`set` / `addRule` / `addExclude` / `setUrl`。**任何未在白名单里的键、或类型/范围不合法，整份丢弃**（不做部分应用）。

补丁体上限 64 KB。

## 3. 白名单（8 键，客户端与服务端必须一字不差）

```
mem.ceilingPct     int    30..95    内存上限百分比
mem.limitMb        int    512..16384
zip.tolerantAscii  bool             zip 文件名编码混用时按 GBK 重试
zip.eagerScan      bool             解包前先扫本地头（慢但更耐坏包）
updater.strictHash bool             更新包强制校验 sha256
feed.mirror        url             资源/补丁镜像前缀
log.level          enum   quiet|normal|verbose
dlc.excludeDirs    string[]         导入时跳过的 DLC 目录名
```

## 4. 客户端校验顺序

1. `keyId` 匹配；
2. 按 `versionCode` 与 `rollout` 选一条未装过的；
3. 下载补丁体，`sha256` 比对；
4. RSA-2048 / SHA256withRSA 验签（公钥内置客户端，私钥只在发布机）；
5. `ops` 过白名单与类型校验；
6. 写 `prev` 快照 → 落库 → `POST /api/patch/result` 回报。

任一步失败：**不落库**，回报失败原因，界面只说一句人话（"补丁签名无效，已丢弃"）。

## 5. 回滚

`PatchStore` 在应用前把旧值快照进 `prev`。回滚 = 发布一条"把值写回旧值"的补丁，或客户端本地 `rollback()` 直接还原快照。两条路都保留。

## 6. 发布流程（维护者）

1. 写补丁体 JSON（只改白名单键）；
2. `sha256` + 私钥签名 → 生成索引条目；
3. 提交 `patches/<id>.json` 与更新后的 `patches/index.json`；
4. 客户端下次静默检查即生效（`rollout` 控制放量）。

私钥不进仓库、不进服务器，只在发布机。
