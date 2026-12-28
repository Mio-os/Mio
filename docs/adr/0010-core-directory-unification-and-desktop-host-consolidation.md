# ADR-0010: `core/` 根目录统一、桌面宿主 Rust 收口与核心边界提纯

- **状态**：Accepted
- **日期**：2026-12-28
- **关联**：承接 [ADR-0007](0007-rust-single-core-retirement-of-jvm.md) 与 [ADR-0009](0009-android-workspace-isolation-and-legacy-core-purge.md)（不回改既有已生效决议）

## 背景

[ADR-0009](0009-android-workspace-isolation-and-legacy-core-purge.md) 清退旧 Android `:core:*` 命名空间并隔离 `android/` 后，仓库顶层已空出 `core/` 名称，但 Rust 逻辑仍遗留三处结构性不整洁：

1. **双核过渡期目录名滞留**：仓库唯一后端核心目录仍名 `core-rs/`，并在门禁、CI、Gradle、桌面打包脚本与文档中形成 40 余处路径引用，与 `android/`、`desktop/`、`website/` 四端并立命名不对称。
2. **`core/` 外游离桌面宿主编排 Rust**：`desktop/src-tauri/` 游离在 Rust 核心 workspace 之外，承载了约 1,590 行与 `mio-server-rs` 强耦合的 Sidecar 进程探测/随机 Token/`MIO_READY` 握手（`sidecar.rs`）及冷启动崩溃自愈状态机（`bootstrap.rs`），使桌面壳混装窗口胶水与内核生命周期逻辑。
3. **公共核心内部存在两处边界瑕疵**：`mio-server/src/routes/host_fs.rs` 直接内嵌 5 处 OS 特定分支（Windows 盘符枚举、`USERPROFILE` 等）；`mio-llm` 使用进程级全局静态 `RwLock`（`HOST_IMAGE_ENCODER`）承载宿主机图片编解码器，破坏多 `AgentKernel` / `LlmClient` 实例并发隔离。

## 决策

1. **顶层目录统一正名为 `core/`（保留对外二进制名 `mio-server-rs`）**：
   - 将 `core-rs/` 整体迁移至 `core/`，同步全仓 41 个非历史归档活文件引用、清理无效 `exclude = ["fuzz"]` 与确认零引用的遗留 Kotlin 枚举（`Schedule.kt`/`ConfigScope.kt`），保持 `AGENTS.md` 符号链接与 `core/scripts/build-android-so.sh` LF 换行。
   - 对外发行产物名 `mio-server-rs` 保持不变，保障便携版与已装机用户覆盖升级零破坏。
   - 在 `tools/check_docs_and_contracts.py`（`docGate`）增设防复辟守卫（禁止顶层 `core-rs/` 目录及非 `docs/adr/` 活文件回流旧路径，精确放行第三方 `javascriptcore-rs*` 与 `mio-server-rs`）；在 `tools/hygiene_gate.py` 增设 `core/{crates,platforms}` 缺失目录 Fail-Closed 断言。
2. **桌面宿主编排收口为极轻量 crate `core/platforms/desktop-host`（`mio-desktop-host`）并锁死 H21 薄壳门禁**：
   - 将 `sidecar.rs` 与 `bootstrap.rs` 整体迁入 `core/platforms/desktop-host`，以强类型 `SidecarHostPaths` 彻底解耦 `tauri::AppHandle` 与编译期 `CARGO_MANIFEST_DIR` 位置假设；`mio-desktop-host` 仅允许 `serde`/`serde_json`/`getrandom` 三项极轻依赖（零 `tauri`、零 `tokio`/`rusqlite`/`rquickjs` 等核心重依赖）。
   - `desktop/src-tauri/` 退化为纯窗口与桌宠浮窗薄壳（仅保留 `main.rs`、`lib.rs`、`window_bounds.rs`，移除未使用的 `desktop_runtime_info` 命令），经路径依赖引用 `mio-desktop-host`。
   - `tools/hygiene_gate.py` 新增 **H21** 机械门禁，同时锁死 `desktop/src-tauri/src/` 3 文件白名单、`desktop/src-tauri/Cargo.toml` 4 依赖白名单及 `core/platforms/desktop-host/Cargo.toml` 3 依赖白名单。
3. **桌面宿主机 OS 根目录原语下沉 `HostOsFsEnv`**：
   - 在 `core/crates/mio-tools/src/platform.rs` 新增轻量同步插槽 `HostOsFsEnv`（挂于 `PlatformAdapters.host_os_fs`），由 `core/platforms/desktop/src/host_os_fs.rs` 实现 `DesktopHostOsFsEnv` 并在桌面适配器默认注入；`mio-server/src/routes/host_fs.rs` 彻底清除全部 `#[cfg(target_os = ...)]` 分支，Android `HostFsBackend` 整套接管链路保持不变且零循环依赖。
4. **消除 `HOST_IMAGE_ENCODER` 全局静态单例，改全 3 路实例级透传**：
   - 移除 `mio-llm` 全局静态锁，通过 `encode_image_file_with` / `encode_image_inline_with` / `ChatStreamFormat::build_request_with_encoder`（覆盖全部 5 大方言含 `GeminiInteractions`）与 `LlmClient::with_host_image_encoder` 实现实例级透传，并在 `AgentKernel`、`MediaResolver` 与 `build_tool_image_message` 三路入口全量注入；`LlmClient::stream_once_inner` 在含未预编码本地图片且启用宿主机编码器时隔离至 `tokio::task::spawn_blocking`，杜绝阻塞 Tokio 工作线程。

## 后果与强约束

- `core/` 为全仓唯一 Rust 逻辑根目录；桌面端继续维持 `mio-desktop`（纯窗口薄壳）+ `mio-server-rs`（独立子进程）崩溃隔离架构。
- `docGate` 与 `hygieneGate[H21]` 机械锁死上述目录与依赖白名单，防止后续开发将业务编排或重型依赖重新写回 `desktop/src-tauri/`。
- 所有 `core/` 源码改动在发版或交付前均经 `core/scripts/build-android-so.{ps1,sh}` 校验 `aarch64-linux-android` 编译与 16KB（`0x4000`）ELF 页对齐并同步 `libmio_ffi.so`。
