# 工作区、工作环境与 OS 级沙箱

> **状态**：CANONICAL · **最后核对**：2026-12-15 · **覆盖范围**：Rust / JVM / Android / Desktop

本篇定义 `Workspace`（工作区）、`WorkEnv`（工作环境容器）、Shell 执行轨与 OS 级严格沙箱的权威语义，并如实标注当前双核达成状态（决策背景见 [ADR-0003](../adr/0003-workspace-workenv-separation-and-os-sandbox.md)）。

---

## 1. 核心概念边界

| 概念 | 职责 | 归属目录 / 根视野 |
|---|---|---|
| **工作区（`Workspace`）** | 真实宿主机项目目录；管理会话工作目录、项目内文件操作与工作区记忆。 | 宿主机项目路径（会话目录**永远优先于** `WorkEnv`）。 |
| **工作环境（`WorkEnv`）** | 独立 Linux 容器工具链（Android PRoot）；会话绑定它仅提供工具链与 `target="container"` 执行轨。 | 容器节点点开「文件」页签**只展示该容器内部 `envs/<id>/rootfs/`**（未安装容器返回空态），绝不混入宿主机或工作区文件。 |
| **严格沙箱（`sandboxMode`）** | 全平台统一执行隔离开关（`off` / `strict`）+ 网络策略（`inherit` / `deny`）。 | `strict` 下文件工具硬锁 `sandbox_root`，`workenv_shell` 强制经平台 `SandboxExecutor` 隔离执行，**不可用即 Fail-Closed 拒绝**，绝不降级原生裸 Shell。 |

---

## 2. OS 沙箱底座与 Shell 执行轨

| 平台 | `SandboxExecutor` 隔离底座 | `sandboxBackend` 标识 | Shell 执行轨 |
|---|---|---|---|
| **Windows** | AppContainer（主）/ 低权限令牌（退） | `windows-appcontainer` / `windows-low-il` | `native` / `sandbox` |
| **Linux** | Landlock LSM / Bubblewrap | `linux-landlock` / `linux-bwrap` | `native` / `sandbox` |
| **macOS** | Seatbelt (`sandbox-exec`) | `macos-seatbelt` | `native` / `sandbox` |
| **Android** | PRoot 容器（`strict` 剥离 `/sdcard`） | `android-proot` | `native` / `container` / `adb` / `root`（`sandbox` 复用 PRoot） |

- **代码快照与并行隔离**：
  - 子代理支持 `isolation = "worktree"`（独立 Git worktree 分支作业，避免并行改同一仓库互相覆盖）；
  - Shadow-Git 自动快照默认关闭（`autoCheckpoints = false`），显式开启后按轮次捕获变更、跳过 `>5 MiB` 与二进制文件、保留上限 30 份自动裁剪，支持回滚前生成 `pre_restore` 保护点。

---

## 3. 当前双核真实达成状态（防幻觉核对表）

| 能力项 | JVM 核 | Rust 核 | 关键源码与已知待对齐差距 |
|---|---|---|---|
| **OS 严格沙箱（Win / Linux / macOS / Android PRoot）** | Android PRoot 已接 | **已全平台落地** | [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [platforms/windows](../../core-rs/platforms/windows/src/lib.rs) · [platforms/desktop](../../core-rs/platforms/desktop/src/lib.rs) |
| **`/api/v1/linux-env*` 容器装卸与 SSE 进度** | 已对齐 | **已通过 `LinuxEnvBackend` 接通** | [platform.rs](../../core-rs/crates/mio-tools/src/platform.rs) · [platforms/android](../../core-rs/platforms/android/src/lib.rs) |
| **WorkEnv 文件浏览指向容器 `rootfs/`** | **已对齐**（[WorkEnvFileRepositoryImpl.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/WorkEnvFileRepositoryImpl.kt)） | ⚠️ **待对齐** | [workenv_store.rs](../../core-rs/crates/mio-tools/src/workenv_store.rs) 当前 `root_dir` 仍指 `files/` 且统计/列目录未用 `symlink_metadata` |
| **目录优先级（Workspace 优先）& 清理废弃 `nativeShell`** | **已对齐** | ⚠️ **待对齐** | [runner/mod.rs](../../core-rs/crates/mio-kernel/src/runner/mod.rs) 仍以 `workenv.host_path` 优先，[runner/ports.rs](../../core-rs/crates/mio-kernel/src/runner/ports.rs) 仍存在旧 `native_shell_allowed` 拦截 |
| **Android 默认工作目录 & `/workenvs/fs/*` 根适配** | **已对齐** | ⚠️ **待对齐** | [mio-kernel/src/lib.rs](../../core-rs/crates/mio-kernel/src/lib.rs) 固定用私有目录，`host_fs.rs` 未接 Android 根目录插头 |
| **Android `adb` / `root` 特权轨 & 未绑 `workenvId` 调 `target="container"` 报错** | **已对齐**（[ShellBackendRouter.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/env/ShellBackendRouter.kt)） | ⚠️ **待对齐** | [process.rs](../../core-rs/crates/mio-tools/src/process.rs) 缺 `adb`/`root` 平台插头；Android 桥在 `sandboxStrict=false` 时需强校验 `workenvId` 非空 |

> 上表 `⚠️ 待对齐` 项为当前真实源码差距；完成修复后必须在同提交中将对应行更新为 `已对齐`。
