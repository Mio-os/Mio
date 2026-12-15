# ADR-0001: 双核同协议无头架构与平台私有插头解耦

- **状态**：Accepted
- **日期**：2026-12-15

## 背景
Mio 同时覆盖 Android 移动端、Windows/macOS/Linux 桌面端与无头云端服务器。单靠 Android 进程内 JVM 核无法低占用独立运行于桌面与云端，而在公共核心中混入 OS 条件分支会破坏跨端复用。

## 决策
1. **双核同协议无头化**：保留 JVM/KMP 先锋核（`core/*`）并演进 Rust 正式无头真核（`core-rs/crates/*`），双核严格共享 `/api/v1/*` HTTP/SSE 协议、`enc:v1:` AES-256-GCM 密文格式与 5 库 SQLite（`mio.db` / `usage.db` / `knowledge.db` / `memory.db` / `runtime.db`）结构。
2. **公共核零平台分支**：`core/*` 与 `core-rs/crates/*` 严禁 OS 特例业务；一切宿主机能力（PRoot 容器、无障碍、CDP 浏览器、OS 沙箱、Win32 UIA、密钥链）下沉至 `platform/<os>/*` 与 `core-rs/platforms/<os>/`，启动时经统一插槽（`PlatformAdapters` / Koin DI）注入。
3. **部署形态分离**：桌面端以 Tauri 2 Sidecar 拉起 `mio-server-rs --port 0 --ready-json`；Android 通过 `mio-ffi`（16KB 对齐 `libmio_ffi.so` + 单通道 JNI 桥）或 `:mio_server` 回环托管；云端单二进制直跑并可选同端口托管静态 Web UI。

## 后果与强约束
- 双核契约由 [docs/specs/contracts.json](../specs/contracts.json) 与 `contractGate` 机械校验，禁止手工自由分叉。
- 模块依赖方向由 `./gradlew architectureBoundaryGate` 强门禁保护。
