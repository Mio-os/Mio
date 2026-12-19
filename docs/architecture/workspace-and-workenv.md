# 工作区、工作环境与 OS 级沙箱

> **状态**：CANONICAL · **最后核对**：2026-12-18 · **覆盖范围**：Rust / JVM / Android / Desktop

本篇定义 `Workspace`（工作区）、`WorkEnv`（工作环境容器）、四轨 Shell、OS 级严格沙箱、Shadow-Git 检查点与 Git Worktree 隔离的权威语义，并如实标注当前双核真实达成状态（决策背景见 [ADR-0003](../adr/0003-workspace-workenv-separation-and-os-sandbox.md)）。

---

## 1. 核心概念边界与目录优先级

| 概念 | 职责与元数据位置 | 根视野与删除边界 |
|---|---|---|
| **工作区（`Workspace`）** | 真实宿主机项目目录，管理会话工作目录、项目内文件/补丁操作与工作区记忆；元数据存于 `workenv/workspaces/workspaces.json`（默认种入 `default`）。 | 会话目录**永远优先于** `WorkEnv`（`workspaceCwd` → `workspaceId` → `workenvId.hostPath` → `default_dir`）。删除 `Workspace` 仅删元数据，**绝不删宿主机项目文件**。 |
| **工作环境（`WorkEnv`）** | 独立 Linux 容器/工具链（Android PRoot：`envs/<id>/meta.json`）；会话绑定它仅提供工具链与 `target="container"` 执行轨。 | 容器节点点开「文件」页签**严格只展示该容器内部 `envs/<id>/rootfs/`**（未安装容器返回空态/404），绝不混入宿主机或工作区文件；删除 `WorkEnv` 清 `envs/<id>/` 但不删用户 `hostPath`。 |
| **严格沙箱（`sandboxMode`）** | 协议级执行隔离开关（`off` / `strict`）+ 网络策略（`inherit` / `deny`）。 | Rust `strict` 下：文件工具硬锁 `sandbox_root`，禁用跨 UID 特权文件桥，`workenv_shell` 强制走平台 `SandboxExecutor` 且**不可用即 Fail-Closed 拒绝**，绝不静默降级原生裸 Shell；统一剥离 12 个敏感环境变量并遮蔽 `.ssh`/`.aws`/`.gnupg`/`.kube`/`.docker`。 |

---

## 2. OS 沙箱底座与 Shell 执行轨（Rust 正式核）

| 平台 | `SandboxExecutor` 隔离底座（按真实优先级） | `sandboxBackend` 标识 | Shell 执行轨 | 已知物理边界 / 现态限制 |
|---|---|---|---|---|
| **Windows** | **主**：AppContainer 按工作区 FNV-1a 独立 SID + 严格 Job Object（`KILL_ON_JOB_CLOSE`）；**退**：Low-IL 受限令牌 | `windows-appcontainer` / `windows-low-il` | `native` / `sandbox` | 当 `sandboxNetwork="deny"` 且 AppContainer 不可用时已严格 Fail-Closed 拒绝回落 Low-IL |
| **Linux** | **主**：Bubblewrap (`bwrap --unshare-pid [--unshare-net]`)；**退**：Landlock LSM ABI V5（断网 `PartiallyEnforced` 立即 Fail-Closed） | `linux-bwrap` / `linux-landlock` | `native` / `sandbox` | `bwrap` 为第一优先级（非敏感 `$HOME` 仍可读），Landlock V5 仅拦 TCP（无 UDP），缺 `seccomp` 过滤器 |
| **macOS** | Seatbelt (`/usr/bin/sandbox-exec`) | `macos-seatbelt` | `native` / `sandbox` | 写保护 + 5 个敏感目录读保护 + 可选 `(deny network*)` |
| **Android** | PRoot 容器（剥离 `/sdcard`、空绑 `/etc/resolv.conf`、`RootfsDoctor` 校验、实时探测 `proot_ready`） | `android-proot` | `native` / `container` / `adb` / `root`（`sandbox` 复用 PRoot） | PRoot 无内核网络命名空间，断网仅靠 `/etc/resolv.conf`（直连 IP 与容器内覆写尚未物理隔离） |

### Shell 路由、前台转后台与代码隔离
- **四轨路由**：`strict` 强制 `sandbox`；`off` 下 `target="auto"` 优先读取默认特权轨（`adb`/`root`），否则走 `native`（JVM 可按偏好选 `container`）；未绑 `workenvId` 调 `target="container"` 立即报错。
- **健康进程零误杀与前台协作取消**：前台默认 `wait_seconds = 30`（范围 `1..300s`），超时自动无缝转后台返回 `process_id`（`ForegroundKillGuard` 显式 `.disarm()`）；回合停止/取消（`/stop`、`/cancel`、`/runs/{runId}/cancel`）仅经 `3s` 协作收尾窗口与 `ForegroundKillGuard` RAII 整树强杀**当前前台等待中的命令**（Windows `taskkill /PID <pid> /T /F` + `CREATE_NO_WINDOW` / AppContainer & Low-IL Job Object；Unix `process_group(0)` + `pkill`/`kill -9 -<pgid>`），同步落定 `state="cancelled"` 并先广播 `Invalidate(background_jobs)` 再发 `Terminal(CANCELLED)`，绝不误杀已 `run_in_background=true` 或超时晋升后台的健康作业；`DELETE /api/v1/sessions/{id}` 则经 `teardown_session_runtime` → `ProcessManager::stop_all_for_session` 精准终止归属被删会话的全部运行中 Shell 进程。双核进程表均受硬上限约束（`16`/会话、`32`/全局、`30` 条已完成 LRU），Rust 内存日志环 `4 MiB`，JVM 落盘日志上限 `256 MiB` 并独有 `SleepCommandGuard`（拦前台 `sleep >= 25s`）与真 `SIGINT`。
- **并行与快照隔离**：
  - **Git Worktree**（`isolation = "worktree"`）：Rust 建于 `<data_dir>/worktrees/<slug>`（分支 `mio/subagent/<slug>`，Windows 3×80ms 句柄重试）；JVM 建于 `<repoRoot>/.mio-worktrees/<shortId>`（分支 `mio/subagent-<shortId>`，`15s` 超时 + `GIT_TERMINAL_PROMPT=0`）。
  - **Shadow-Git 自动快照（仅 Rust）**：默认关闭（`autoCheckpoints = false`）；独立 bare 仓（`GIT_DIR` + `GIT_WORK_TREE` + 临时索引，不碰用户 `.git/`），首改工具前每回合截 1 次，跳过 `>5 MiB` 与二进制，每工作区留 `30` 份 LRU，恢复前必建 `pre_restore` 保护点（[checkpoint.rs](../../core-rs/crates/mio-tools/src/checkpoint.rs)）。

---

## 3. 当前双核真实达成状态（防幻觉核对表）

| 能力项 | Rust 核现态 | JVM 核现态 | 权威源码落点 |
|---|---|---|---|
| **OS 严格沙箱（`sandboxMode`/`sandboxNetwork`）** | ✅ 全平台已接线（见上表已知边界） | ❌ **未接线**：`core/workenv/` 全模块未读取 `sandboxMode`/`sandboxNetwork`；`DesktopSandboxBackends` 仅 `target="container"` 触发且 Windows 退化为纯环境变量清理 | [sandbox.rs](../../core-rs/crates/mio-tools/src/sandbox.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [DesktopSandboxBackends.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/sandbox/DesktopSandboxBackends.kt) |
| **`/api/v1/linux-env*` 容器装卸与 SSE 进度** | ✅ 经 `LinuxEnvBackend` 对齐，带 `500ms` 后台轮询推送 `invalidate(linux_env)` | ✅ 容器安装器完整（Alpine 4 镜像源 + `RootfsDoctor` + 下载 `spec.sha256` 完整性校验失败自动清理切换） | [platform.rs](../../core-rs/crates/mio-tools/src/platform.rs) · [routes/sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs) · [RootfsInstaller.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/linuxenv/RootfsInstaller.kt) |
| **WorkEnv 文件浏览 `rootfs/` + 软链防护** | ✅ `symlink_metadata` + `canonicalize` 边界防逃逸 | ⚠️ `rootfs/` 门控对齐，但 `HostDirectoryRootView`/`FileOps.stats` 列举与统计跟随软链 | [workenv_store.rs](../../core-rs/crates/mio-tools/src/workenv_store.rs) · [WorkEnvFileRepositoryImpl.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/WorkEnvFileRepositoryImpl.kt) |
| **目录优先级（Workspace 优先）** | ✅ 回合执行器与 `permission_env` 路由均已对齐 | ✅ `WorkEnvEngine` 与 `WorkEnvPermissionEnvironment` 对齐 | [runner/mod.rs](../../core-rs/crates/mio-kernel/src/runner/mod.rs) · [WorkEnvEngine.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/WorkEnvEngine.kt) |
| **Android 宿主机浏览 `/workenvs/fs/*` & 跨 UID 特权文件桥** | ✅ 经 `HostFsBackend` & `PrivilegedFileBackend` 对齐（`strict` 严格禁用特权回退） | ✅ `HostDirectoryBrowser` & `PrivilegedFileBridge` 对齐（未判 `sandboxMode`） | [host_fs.rs](../../core-rs/crates/mio-server/src/routes/host_fs.rs) · [workenv_priv.rs](../../core-rs/crates/mio-tools/src/workenv_priv.rs) · [PrivilegedFileBridge.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/env/PrivilegedFileBridge.kt) |
| **Shadow-Git 自动快照与回滚** | ✅ 已落地（含 `/sessions/{id}/checkpoints*` 路由） | ❌ **未实现**（仅保留配置字段） | [checkpoint.rs](../../core-rs/crates/mio-tools/src/checkpoint.rs) · [routes/sessions.rs](../../core-rs/crates/mio-server/src/routes/sessions.rs) |
| **工作区检索加速** | ✅ 进程内直嵌 `ignore` + `globset` + `regex`（零外部二进制依赖） | ✅ 托管下载 `rg 14.1.1` / `librg.so` + `KotlinSearch` 兜底 | [search.rs](../../core-rs/crates/mio-tools/src/search.rs) · [RipgrepRunner.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/probe/RipgrepRunner.kt) |
