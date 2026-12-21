# ADR-0007: Rust 单核收口与 JVM 后端核物理退役

- **状态**：Accepted
- **日期**：2026-12-19（补录定稿：2026-12-21）
- **Supersedes**：[ADR-0001](0001-dual-kernel-shared-protocol.md)

## 背景

在 [ADR-0001](0001-dual-kernel-shared-protocol.md) 的早期双核过渡期，项目并行维护 JVM 先锋后端核（`:server` + 14 个 `:core/*` 后端模块 + 3 个 `:platform:android/*` JVM 仓储/知识/插件适配模块）与 Rust 正式核（`core-rs/crates/*`）。双核并存带来三大硬痛点：

1. **双写漂移**：协议、工具、上下文压缩、权限与备份逻辑必须在 Kotlin 与 Rust 间维护两套平行实现，容易出现序列化不互通（如 `mcp_app`/`hook` 部件与 `DOOM_LOOP_TRIPPED` 终态）和单核修复漏同步。
2. **双倍开发与构建成本**：每改动一条链路都要双边验证并承受 Gradle + Cargo 双重编译膨胀。
3. **移动端双引擎切换包袱**：Android 端曾保留“本地 JVM 引擎 / 本地 Rust 引擎”双轨切换 UI 与旧 Room 回退路径，增加了启动复杂度与状态不一致风险。

随着 Rust 核在桌面端（Tauri 2 Sidecar）、云端独立服务以及 Android 单进程直嵌（16KB 对齐 `libmio_ffi.so` + 9 域 JNI 反向插头桥）全线成熟，双核过渡使命完成。

## 决策

1. **Rust 成为全平台唯一正式无头真核**：`core-rs/crates/*`（12 个公共 crate）+ `core-rs/platforms/{android,desktop,windows}`（3 个平台适配 crate）作为全端唯一后端运行时，统一承载 `/api/v1/*` 全部 324 个 HTTP/SSE 端点、`enc:v1:` AES-256-GCM 密文落盘与 3 库 SQLite（`mio.db` / `knowledge.db` / `memory.db`，26 表 / 239 列）。
2. **物理删除原 JVM 后端核**：彻底移除 `:server` 与 18 个 JVM 后端模块，以及 Android 端“引擎切换”设置项与 JVM Room 回退路径。
3. **Kotlin `core/*` 收口为薄客户端契约与原生插头**：保留 `:core:model`、`:core:domain`、`:core:server-api`、`:core:remote`（及少量待逐步清理的遗留支撑模块），所有 Android 业务页面统一通过 `core:remote` 经 HTTP/SSE 访问本机 `libmio_ffi.so`（回环 `127.0.0.1:0`，局域网开放时同进程热切 `0.0.0.0:<port>` + 前台保活）或远端节点。
4. **Android 9 域 JNI 反向插头桥**：宿主机私有能力统一经 `AndroidRustHostBridge`（`keystore` / `browser` / `device` / `workenv` / `linux_env` / `host_fs` / `media` / `webgrab` / `system` 9 域）反向注入 Rust `PlatformAdapters`，保持公共核零 OS 业务分支。

## 后果与强约束

- 权威现态文档分域沉淀于 [docs/core/](../core/README.md)、[docs/api/](../api/README.md)、[docs/tools/](../tools/README.md) 与 [docs/clients/android-host-and-jni.md](../clients/android-host-and-jni.md)。
- 线协议、能力表、SSE 失效域与 3 库 239 列结构由 [docs/specs/contracts.json](../specs/contracts.json)、[docs/specs/sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) 与 `contractGate` 机械锁死。
- `core/*` 残留的历史遗留代码（如 `core:tools`/`core:plugin` 未接线部分）仅作为后续清理对象，严禁再向其中新增后端业务逻辑。
