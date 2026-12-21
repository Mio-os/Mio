# ADR-0001: Rust 单核无头架构与平台私有插头解耦（原双核过渡已收口）

- **状态**：Superseded by [ADR-0007](0007-rust-single-core-retirement-of-jvm.md)（原双核过渡方案已由 2026-12-19 Rust 单核收口正式替代）
- **日期**：2026-12-15（更新：2026-12-19）

## 背景
Mio 同时覆盖 Android 移动端、Windows/macOS/Linux 桌面端与无头云端服务器。早期过渡期曾并行维护 JVM 先锋核与 Rust 正式核，导致每一项协议与业务逻辑都需双写对齐、维护成本翻倍且易生行为漂移。随着 Rust 核在 Android（`libmio_ffi.so` + JNI 5 大原生插头）、桌面 Sidecar 与独立服务端全面落地，双核过渡期正式结束。

## 决策
1. **Rust 唯一无头真核**：`core-rs/crates/*` 成为全平台唯一后端真核，统一承载 `/api/v1/*` HTTP/SSE 协议、`enc:v1:` AES-256-GCM 密文格式与 3 库 SQLite（`mio.db` / `knowledge.db` / `memory.db`）黄金契约。物理删除原 JVM 后端核（`:server`、14 个 `:core/*` 后端模块及 3 个 `:platform:android/*` JVM 仓储/知识/插件适配模块），Kotlin `core/*` 收口为 Android 薄客户端契约（`model` / `domain` / `server-api` / `remote`）与原生硬件插头契约。
2. **公共核零平台分支**：`core-rs/crates/*` 与 `core/*` 严禁 OS 特例业务；一切宿主机能力（PRoot 容器、无障碍、CDP 浏览器、OS 沙箱、Win32 UIA、密钥链）下沉至 `platform/<os>/*` 与 `core-rs/platforms/<os>/`，启动时经统一插槽（`PlatformAdapters` / `AndroidRustHostBridge`）注入。
3. **部署形态收口**：桌面端以 Tauri 2 Sidecar 拉起 `mio-server-rs --port 0 --ready-json`；Android 收口为**单进程直嵌 Rust**（16KB 对齐 `libmio_ffi.so` + 单通道 JNI 桥，平时回环 `127.0.0.1:0`、开放局域网时同进程热切 `0.0.0.0:<port>` + 前台保活，零 JVM Room 回退）；云端单二进制直跑并可选同端口托管静态 Web UI。

## 后果与强约束
- Rust 真核、Android 客户端契约（`core:model` / `core:server-api`）与 Desktop TS 由 [docs/specs/contracts.json](../specs/contracts.json) 与 `contractGate` 机械校验，禁止手工自由分叉。
- 模块依赖方向由 `./gradlew architectureBoundaryGate` 强门禁保护。
