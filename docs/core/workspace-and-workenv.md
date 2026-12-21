> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：`PlatformAdapters` 9 大宿主 Trait、4 平台 OS 沙箱精确实现、`ProcessManager` 进程状态机、Shadow-Git、Worktree 与 `HostFsBackend`

# 工作区、工作环境、OS 沙箱与托管进程引擎

核心源码：[platform.rs](../../core-rs/crates/mio-tools/src/platform.rs) · [sandbox.rs](../../core-rs/crates/mio-tools/src/sandbox.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [process_os.rs](../../core-rs/crates/mio-tools/src/process_os.rs) · [workspace.rs](../../core-rs/crates/mio-tools/src/workspace.rs) · [workenv_store.rs](../../core-rs/crates/mio-tools/src/workenv_store.rs) · [checkpoint.rs](../../core-rs/crates/mio-tools/src/checkpoint.rs) · [worktree.rs](../../core-rs/crates/mio-tools/src/worktree.rs) · `core-rs/platforms/{windows,desktop,android}/`

---

## 一、`PlatformAdapters` 9 大宿主插槽契约（零平台分支底座）

公共核（`core-rs/crates/*`）绝不写 OS 特例业务；所有宿主机差异通过 [platform.rs](../../core-rs/crates/mio-tools/src/platform.rs) 中的 **9 大 Trait 插槽**在启动期注入：

| # | Trait 插槽 | Windows / Desktop 注入实现 | Android 注入实现（JNI 桥） |
|---:|---|---|---|
| 1 | `SandboxExecutor` | Win: AppContainer / Linux: bwrap+Landlock / macOS: Seatbelt | `AndroidProotSandboxExecutor`（PRoot 容器 + 特权 `adb`/`root` 轨） |
| 2 | `BrowserBackend` | `CdpBrowserBackend`（本机 Chrome/Edge CDP） | `AndroidBrowserBridge`（隔离世界 WebView） |
| 3 | `DeviceBackend` | `WindowsDeviceBackend`（UIA STA / GDI / SendInput）；macOS/Linux `None` | `AndroidDeviceBridge`（无障碍 / Shizuku / Root / VirtualDisplay） |
| 4 | `HostFsBackend` | `None`（走原生桌面实现） | `AndroidHostFsBridge`（外部存储 / Shizuku / Root 浏览） |
| 5 | `LinuxEnvBackend` | `None`（`/api/v1/linux-env*` 返回 501） | `AndroidLinuxEnvBridge`（PRoot 镜像安装/卸载/状态） |
| 6 | `PrivilegedFileBackend` | `None` | Android Shizuku/Root 跨 UID 文件读写回退（`Strict` 模式下恒禁） |
| 7 | `HostMediaCodecBackend` | `None`（纯魔数校验） | Android `MediaMetadataRetriever` 视频可读性与宽高探测 |
| 8 | `WakeupSchedulerBackend` | `None` | Android `AlarmManager` / `JobScheduler` 定时唤醒 |
| 9 | `WebGrabBackend` | `None`（纯 HTTP） | `AndroidWebGrabBridge`（离屏 WebView 抓取 + Google Lens 上传） |

---

## 二、4 平台 OS 沙箱精确实现（`SandboxMode::Strict` Fail-Closed）

`SandboxMode::Strict` 铁律：**工作区文件工具硬锁 `sandbox_root`（禁绝对路径、禁特权回退），`workenv_shell` 与工作区 `.mio/hooks.json` 强制走平台隔离底座，无可用底座时直接报错拒绝降级原生裸 Shell**。

| 平台 | 沙箱后端标识 (`sandboxBackend`) | 源码位置 | 真实隔离与断网机制 |
|---|---|---|---|
| **Windows** | `windows-appcontainer` / `windows-low-il` | `platforms/windows/src/{sandbox,appcontainer,job}.rs` | 创建独立 **AppContainer Profile SID**（或降级 Low-IL），仅对 `workspace_root` 与 `.mio-sandbox-tmp` 授予最小 ACL，挂载 Win32 Job Object（退出强杀子进程树）；`SandboxNetworkPolicy::Deny` 移除 `internetClient` 能力 SID 实现内核级断网；通过 `MIO_SANDBOX_CWD` 传递工作目录 |
| **Linux** | `linux-bwrap` / `linux-landlock` | `platforms/desktop/src/unix_sandbox.rs` | 优先 Bubblewrap (`bwrap`) 挂载只读系统路径 + 可读写 `workspace_root` + 独立 PID/IPC 命名空间（`Deny` 时加 `--unshare-net` 断网）；次选内核 **Landlock V5** 文件系统限制 |
| **macOS** | `macos-seatbelt` | `platforms/desktop/src/unix_sandbox.rs` | 生成受限 SBPL Profile 经 `sandbox-exec` 仅放行 `workspace_root` 写权限，`Deny` 时阻断 `(deny network*)` |
| **Android** | `android-proot` | `platforms/android/src/sandbox_bridge.rs` | 在已安装 Linux Rootfs 中运行 PRoot；`Strict` 模式严禁挂载 `/storage/emulated/0`，未安装镜像 Fail-Closed 拒跑 |

**环境变量净化（`apply_scrubbed_env`）**：沙箱与受限子进程自动剥离 12 项敏感凭据环境变量（含 `MIO_SERVER_TOKEN`/`MIO_ADMIN_TOKEN`/`MIO_AUTH_TOKEN` 及云密钥），并将 `TEMP`/`TMP` 重定向至工作区内 `.mio-sandbox-tmp`。

---

## 三、`ProcessManager` 进程状态机与 `OutputBuffer`

源码：[process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [process_os.rs](../../core-rs/crates/mio-tools/src/process_os.rs)

1. **原子容量守卫（`CapacitySlotGuard`）**：单会话运行中上限 **`16`**、全局上限 **`32`**，先持锁占位再 `spawn` 彻底消除并发 TOCTOU；每会话已结束历史保留最近 **`30`** 条（按 `started_at` 淘汰）。
2. **`4 MiB` 环形 `OutputBuffer` + `Utf8StreamDecoder`**：`stdout`/`stderr` 双 4 KiB 读管经跨块 UTF-8 解码器汇入单一 4 MiB 环形缓冲；超限按 UTF-8 字符边界从头 `drain` 并累加单调 `base_offset`，保障 `workenv_process` / `job_output` 切片永不截断半个汉字。
3. **整树强杀与 `ForegroundKillGuard`**：
   - Windows 使用 `taskkill /PID <pid> /T /F`（2s）；Unix 启动设 `process_group(0)`，强杀组合 `pkill -9 -P` + `kill -9 -<pgid>` + `kill -9 <pid>`；退出后给输出管道 250ms 排空；
   - 前台等待期间取消立即触发 `ForegroundKillGuard` 强杀整树并在 2.5s 内落定终态；若前台超时转后台则 `disarm()` 保留运行并交由 `on_terminal` 驱动 `bg_receipts`。

---

## 四、ADR-0003 根目录解析、Shadow-Git 与 Git Worktree

1. **工作区根目录解析优先级（ADR-0003，`effective_config.rs`）**：
   `workspaceCwd`（非空、非 `"/workspace"` 且存在） > `workspaceId`（查 `WorkspaceStore`） > `workenv.host_path` > `default_dir`。
2. **Shadow-Git 独立影子快照（[checkpoint.rs](../../core-rs/crates/mio-tools/src/checkpoint.rs)）**：
   - 索引存 `<data_dir>/checkpoints/index.db`，裸仓存 `<data_dir>/checkpoints/repos/<ws>.git`，用临时 `GIT_INDEX_FILE` 驱动 `add -A → write-tree → commit-tree → update-ref`，**零侵入用户自己的 `.git/`**；
   - 自动扫描 `> 5 MiB` 大文件写入动态 `info/exclude`；默认关闭（`autoCheckpoints = false`），开启后每回合首次写工作区前原子拍 1 次；恢复前强制预拍 `pre_restore` 快照保证可撤销。
3. **子代理 Git Worktree 隔离（[worktree.rs](../../core-rs/crates/mio-tools/src/worktree.rs)）**：
   - `agent_run(isolation="worktree")` 在 `<data_dir>/worktrees/<slug>` 创建分支 `mio/subagent/<slug>`；子代理终结时自动检查 `status --short`/`diff --stat`/`commits_ahead`，零改动自动清理 worktree 与分支，有改动保留并附 diff 摘要。
