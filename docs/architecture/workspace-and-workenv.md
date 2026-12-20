# 工作区、工作环境与 OS 级沙箱

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust 真核 / 平台插头 / Android & Desktop 外壳

本篇定义 `Workspace`（工作区）、`WorkEnv`（工作环境容器）、四轨 Shell、全平台 OS 级严格沙箱、Shadow-Git 自动快照与 Git Worktree 隔离的权威语义与功能文件簇（决策背景见 [ADR-0003](../adr/0003-workspace-workenv-separation-and-os-sandbox.md)）。

---

## 1. 核心概念边界与目录优先级

| 概念 | 职责与元数据位置 | 根视野与删除边界 |
|---|---|---|
| **工作区（`Workspace`）** | 真实宿主机项目目录，管理会话工作目录、项目内文件/补丁操作与工作区记忆；元数据存于 `workenv/workspaces/workspaces.json`（默认种入 `default`）。 | 会话目录**永远优先于** `WorkEnv`（`workspaceCwd` → `workspaceId` → `workenvId.hostPath` → `default_dir`）。删除 `Workspace` 仅删元数据与默认配置行，**绝不删宿主机项目文件**。 |
| **工作环境（`WorkEnv`）** | 独立 Linux 容器/工具链（Android PRoot：`envs/<id>/meta.json`）；会话绑定它仅提供工具链与 `target="container"` 执行轨。 | 容器节点点开「文件」页签**严格只展示该容器内部 `envs/<id>/rootfs/`**（未安装容器返回空态/404），绝不混入宿主机或工作区文件；删除 `WorkEnv` 清 `envs/<id>/` 但不删用户 `hostPath`。 |
| **严格沙箱（`sandboxMode`）** | 协议级执行隔离开关（`off` / `strict`）+ 网络策略（`inherit` / `deny`）。 | `strict` 下：文件工具硬锁 `sandbox_root`（`symlink_metadata` + `canonicalize` 防逃逸），强制禁用跨 UID 特权文件桥，`workenv_shell` 强制走平台 `SandboxExecutor` 且**不可用即 Fail-Closed 拒绝**（绝不静默降级原生裸 Shell）；统一剥离 12 个敏感环境变量并遮蔽 `.ssh`/`.aws`/`.gnupg`/`.kube`/`.docker`。无沙箱节点上禁新开 `strict`，但永远允许关闭已开启的 `strict` 防锁死。 |

---

## 2. 全平台 OS 沙箱底座与 Shell 执行轨

| 平台 | `SandboxExecutor` 隔离底座（按真实优先级） | `sandboxBackend` 标识 | Shell 执行轨 | 已知物理边界 / 现态说明 |
|---|---|---|---|---|
| **Windows** | **主**：AppContainer 按工作区 FNV-1a 独立 SID + 严格 Job Object（`KILL_ON_JOB_CLOSE`）；**退**：Low-IL 受限令牌 | `windows-appcontainer` / `windows-low-il` | `native` / `sandbox` | `sandboxNetwork="deny"` 且 AppContainer 不可用时严格 Fail-Closed 拒绝回落 Low-IL；`.mio-sandbox-tmp` 授/撤 ACL 前必检非符号链接/NTFS 联接点且严格收口于 `sandbox_root` 内 |
| **Linux** | **主**：Bubblewrap (`bwrap --unshare-pid [--unshare-net]`)；**退**：Landlock LSM ABI V5（断网 `PartiallyEnforced` 立即 Fail-Closed） | `linux-bwrap` / `linux-landlock` | `native` / `sandbox` | `bwrap` 为第一优先级；Landlock V5 仅拦 TCP（无 UDP），缺 `seccomp` 过滤器 |
| **macOS** | Seatbelt (`/usr/bin/sandbox-exec`) | `macos-seatbelt` | `native` / `sandbox` | 写保护 + 5 个敏感目录读保护 + 可选 `(deny network*)`，拒绝控制字符/换行注入 Profile |
| **Android** | PRoot 容器（经 `LinuxEnvBackend` + `AndroidSandboxBridge` 注入，剥离 `/sdcard`、空绑 `/etc/resolv.conf`、`RootfsDoctor` 校验） | `android-proot` | `native` / `container` / `adb` / `root`（`sandbox` 复用 PRoot） | PRoot 无内核网络命名空间，断网主要靠空绑 `/etc/resolv.conf`；`/api/v1/linux-env*` 安装期配 `500ms` 轮询推送 `invalidate(linux_env)` |

### Shell 路由、前台转后台与快照隔离
- **四轨路由**：`strict` 强制 `sandbox`；`off` 下 `target="auto"` 优先读取默认特权轨（`adb`/`root`），否则走 `native`；未绑 `workenvId` 调 `target="container"` 立即报错。
- **健康进程零误杀、前台转后台与异步回执**：前台默认 `wait_seconds = 30`（范围 `1..300s`），超时自动无缝转后台返回 `process_id`（`ForegroundKillGuard` 显式 `.disarm()`），终态通过后台回执总线回传主循环并原地更新工具卡（见 [tool-execution-semantics.md](tool-execution-semantics.md)）；回合停止/取消（`/stop`、`/cancel`、`/runs/{runId}/cancel`）仅经 `3s` 协作收尾窗口与 `ForegroundKillGuard` RAII 整树强杀**当前前台等待中的命令**（Windows `taskkill /PID <pid> /T /F` + `CREATE_NO_WINDOW` / Job Object；Unix `process_group(0)` + `pkill`/`kill -9 -<pgid>`），同步落定 `state="cancelled"` 并先广播 `Invalidate(background_jobs)` 再发 `Terminal(CANCELLED)`，绝不误杀已 `run_in_background=true` 或超时晋升后台的健康作业；`DELETE /api/v1/sessions/{id}` 经 `teardown_session_runtime` → `ProcessManager::stop_all_for_session` 精准终止归属该会话的全部运行中 Shell 进程。进程表硬限 `16`/会话、`32`/全局、`30` 条已完成 LRU、单进程内存日志环 `4 MiB`。
- **Git Worktree 隔离**：建于 `<data_dir>/worktrees/<slug>`（分支 `mio/subagent/<slug>`，Windows 3×80ms 句柄重试，`WorktreeGuard::drop` 在 Tokio 内走 `spawn_blocking`）。
- **Shadow-Git 自动快照**：默认关闭（`autoCheckpoints = false`）；独立 bare 仓（`GIT_DIR` + `GIT_WORK_TREE` + 临时索引，不碰用户 `.git/`），首改工具前每回合截 1 次，跳过 `> 5 MiB` 与二进制，每工作区留 `30` 份 LRU，恢复前必建 `pre_restore` 保护点（[checkpoint.rs](../../core-rs/crates/mio-tools/src/checkpoint.rs) · `GET/POST /sessions/{id}/checkpoints*`）。

---

## 3. 功能文件簇映射表（Feature File-Cluster Map）

| 功能文件簇 | 核心文件落点 | 职责与依赖关系 |
|---|---|---|
| **工作区与工作环境存储簇** | [workspace.rs](../../core-rs/crates/mio-tools/src/workspace.rs) · [workenv_store.rs](../../core-rs/crates/mio-tools/src/workenv_store.rs) · [workenv_validate.rs](../../core-rs/crates/mio-tools/src/workenv_validate.rs) · [routes/workenv.rs](../../core-rs/crates/mio-server/src/routes/workenv.rs) · [routes/workenvs_full.rs](../../core-rs/crates/mio-server/src/routes/workenvs_full.rs) · [routes/host_fs.rs](../../core-rs/crates/mio-server/src/routes/host_fs.rs) | 负责 Workspace / WorkEnv CRUD、`rootfs/` 隔离文件树与流式原始文件读取、宿主机目录浏览器（防 UNC/ADS/保留名）与 PRoot 安装进度通知。 |
| **进程管理、沙箱抽象与快照簇** | [sandbox.rs](../../core-rs/crates/mio-tools/src/sandbox.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [process_os.rs](../../core-rs/crates/mio-tools/src/process_os.rs) · [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [checkpoint.rs](../../core-rs/crates/mio-tools/src/checkpoint.rs) · [worktree.rs](../../core-rs/crates/mio-tools/src/worktree.rs) | 公共核零 OS 分支；通过 `SandboxExecutor` / `LinuxEnvBackend` / `HostFsBackend` / `PrivilegedFileBackend` 插槽委托平台实现。 |
| **宿主机平台沙箱与 PRoot 簇** | [windows/src/sandbox.rs](../../core-rs/platforms/windows/src/sandbox.rs) · [appcontainer.rs](../../core-rs/platforms/windows/src/appcontainer.rs) · [job.rs](../../core-rs/platforms/windows/src/job.rs) · [unix_sandbox.rs](../../core-rs/platforms/desktop/src/unix_sandbox.rs) · [sandbox_bridge.rs](../../core-rs/platforms/android/src/sandbox_bridge.rs) · [linux_env_bridge.rs](../../core-rs/platforms/android/src/linux_env_bridge.rs) · [RootfsInstaller.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/linuxenv/RootfsInstaller.kt) · [WorkEnvSafLaunchers.kt](../../feature/workenv/src/main/java/com/mine/mio/feature/workenv/component/WorkEnvSafLaunchers.kt) | 实现 Windows AppContainer/Low-IL/Job、Linux bwrap/Landlock、macOS Seatbelt 与 Android PRoot 安装/校验/执行桥；三平台统一收口 `extra_env` 过滤白名单（阻断敏感凭据、动态链接器/PRoot/Android 劫持及 `PATH`/`HOME`/`BASH_ENV`/`COMSPEC`/`SYSTEMROOT` 等关键变量）；Android SAF 导入导出统一切 `Dispatchers.IO` 并在导出缓存落盘前经 `sanitizeSingleFileName` 净化文件名。 |
