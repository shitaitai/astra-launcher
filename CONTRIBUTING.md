# 参与贡献

欢迎 Issue 与 PR。这个项目是"安卓移植版外面的一层壳"，改动面比较窄，请先读 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

## 提交 Issue

- **Bug**：用 App 内「兼容报告」导出 zip（含机型、内存、模组清单、`Player.log` 尾部），按模板贴关键片段。
- **功能**：先说清"哪个入口、点了什么、期望什么"，不要只说"优化一下"。
- **贴日志前请自查**：设备 ID、用户名路径、任何 `key/password/token` 一律打码。

## 提交 PR

1. `src/` 下是 45 个同包 Java 类，用 Java 8 语法（`-source 8`），**不要引入第三方依赖**（客户端不打包任何库）。
2. 提交前跑一遍编译检查（见 [docs/BUILD.md](docs/BUILD.md) 第 2 节）。
3. 一个 PR 只做一件事；顺手重构请单独开 PR。
4. 改到补丁相关代码时，`PatchStore.KEYS` 与服务端 `KEY_SPEC` 必须同时改，PR 里说明。
5. 不要在 PR 里提交 APK、整合包、keystore、私钥。

## 代码风格

- 类内私有工具方法用 `static`，避免无谓对象。
- 所有网络/文件操作必须捕获 `Throwable` 并降级（这个项目跑在奇形怪状的机器上，崩一次就是卸载）。
- 面向用户的文案：一句话说清"发生了什么、要不要动手"，不要抛异常类名。

## 署名

提交作者统一写 **ZOGOS**（`zogos@users.noreply.github.com`）。贡献者名单在 Release notes 里致谢。
