> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：`PlatformAdapters` 9 个宿主 Trait、4 平台 OS 沙箱实现、`ProcessManager` 进程管理、Shadow-Git 快照与 Git Worktree 隔离

# 工作区、工作环境、OS 沙箱与进程管理

核心源码：[platform.rs](../../core-rs/crates/mio-tools/src/platform.rs) · [sandbox.rs](../../core-rs/crates/mio-tools/src/sandbox.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [process_os.rs](../../core-rs/crates/mio-tools/src/process_os.rs) · [workspace.rs](../../core-rs/crates/mio-tools/src/workspace.rs) · [workenv_store.rs](../../core-rs/crates/mio-tools/src/workenv_store.rs) · [checkpoint.rs](../../core-rs/crates/mio-tools/src/checkpoint.rs) · [worktree.rs](../../core-rs/crates/mio-tools/src/worktree.rs) · `core-rs/platforms/{windows,desktop,android}/`

---

## 一、`PlatformAdapters` 宿主适配层（9 个 Trait）

公共核（`core-rs/crates/*`）不包含操作系统特判逻辑；所有宿主机差异能力统一通过 [platform.rs](../../core-rs/crates/mio-tools/src/platform.rs) 定义的 9 个 Trait 在启动阶段注入：

| # | Trait 名称 | Windows / Desktop 注入实现 | Android 注入实现（JNI 桥） |
|---:|---|---|---|
| 1 | `SandboxExecutor` | Win: AppContainer / Linux: bwrap + Landlock / macOS: Seatbelt | `AndroidProotSandboxExecutor`（PRoot 容器 + 特权 `adb` / `root` 轨） |
| 2 | `BrowserBackend` | `CdpBrowserBackend`（本机 Chrome / Edge CDP） | `AndroidBrowserBridge`（隔离世界 WebView） |
| 3 | `DeviceBackend` | `WindowsDeviceBackend`（UIA STA / GDI / SendInput）；macOS / Linux 为 `None` | `AndroidDeviceBridge`（无障碍 / Shizuku / Root / VirtualDisplay） |
| 4 | `HostFsBackend` | `None`（使用原生桌面文件系统实现） | `AndroidHostFsBridge`（外部存储 / Shizuku / Root 浏览） |
| 5 | `LinuxEnvBackend` | `None`（`/api/v1/linux-env*` 返回 501） | `AndroidLinuxEnvBridge`（PRoot 镜像安装、卸载与状态查询） |
| 6 | `PrivilegedFileBackend` | `None` | Android Shizuku / Root 跨 UID 文件读写回退（`Strict` 模式下禁用） |
| 7 | `HostMediaCodecBackend` | `None`（仅做文件魔数校验） | Android `MediaMetadataRetriever` 视频可读性与宽高探测 |
| 8 | `WakeupSchedulerBackend` | `None` | Android `AlarmManager` / `JobScheduler` 定时唤醒 |
| 9 | `WebGrabBackend` | `None`（使用纯 HTTP 抓取） | `AndroidWebGrabBridge`（离屏 WebView 抓取 + Google Lens 上传） |

---

## 二、4 平台 OS 沙箱实现（`SandboxMode::Strict`）

在 `SandboxMode::Strict` 模式下，工作区文件工具被限制在 `sandbox_root` 内（拒绝绝对路径与特权文件回退），`workenv_shell` 与工作区 `.mio/hooks.json` 必须经由平台沙箱后端执行；若当前环境无可用沙箱后端，直接报错（Fail-Closed），不降级回宿主机原生裸 Shell。

| 平台 | 沙箱后端标识 (`sandboxBackend`) | 源码位置 | 隔离机制与断网策略 |
|---|---|---|---|
| **Windows** | `windows-appcontainer` / `windows-low-il` | `platforms/windows/src/{sandbox,appcontainer,job}.rs` | 创建独立 AppContainer Profile SID（或降级 Low-IL），仅对 `workspace_root` 与 `.mio-sandbox-tmp` 授予最小 ACL，并绑定 Win32 Job Object（退出时清理子进程树）；`SandboxNetworkPolicy::Deny` 移除 `internetClient` 能力 SID 实现内核级断网；通过 `MIO_SANDBOX_CWD` 传递工作目录 |
| **Linux** | `linux-bwrap` / `linux-landlock` | `platforms/desktop/src/unix_sandbox.rs` | 优先使用 Bubblewrap（`bwrap`）挂载只读系统目录、可读写 `workspace_root` 及独立 PID / IPC 命名空间（`Deny` 时附加 `--unshare-net`）；次选内核 Landlock V5 文件系统访问限制 |
| **macOS** | `macos-seatbelt` | `platforms/desktop/src/unix_sandbox.rs` | 动态生成受限 SBPL Profile 交由 `sandbox-exec` 执行，仅放行 `workspace_root` 写入权限，`Deny` 时写入 `(deny network*)` |
| **Android** | `android-proot` | `platforms/android/src/sandbox_bridge.rs` | 在已安装的 Linux Rootfs 中运行 PRoot；`Strict` 模式不挂载 `/storage/emulated/0`，未安装镜像时按 Fail-Closed 拒绝执行 |

**子进程环境变量净化（`apply_scrubbed_env`）**：沙箱与受限子进程启动前自动剥离 12 项敏感环境变量（包括 `MIO_SERVER_TOKEN`、`MIO_ADMIN_TOKEN`、`MIO_AUTH_TOKEN` 及常见云厂商密钥），并将 `TEMP` / `TMP` 重定向至工作区内的 `.mio-sandbox-tmp`。

---

## 三、`ProcessManager` 进程生命周期与 `OutputBuffer`

源码：[process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [process_os.rs](../../core-rs/crates/mio-tools/src/process_os.rs)

- **并发容量守卫（`CapacitySlotGuard`）**：单会话运行中进程上限为 `16`，全局运行中上限为 `32`。启动前先持锁占用槽位再执行 `spawn`，避免并发 TOCTOU 竞态；每个会话保留最近 `30` 条已结束进程记录（按 `started_at` 顺序淘汰）。
- **环形输出缓冲（`OutputBuffer` + `Utf8StreamDecoder`）**：`stdout` 与 `stderr` 分别通过 4 KiB 管道读取，经跨块 UTF-8 解码器合并写入 `4 MiB` 环形缓冲区。超出容量时按 UTF-8 字符边界从头部淘汰并累加单调 `base_offset`，保证 `workenv_process` 与 `job_output` 分片读取不会截断多字节字符。
- **进程树清理与 `ForegroundKillGuard`**：
  - Windows 执行 `taskkill /PID <pid> /T /F`（超时 2s）；Unix 启动时设置 `process_group(0)`，终止时依次调用 `pkill -9 -P`、`kill -9 -<pgid>` 与 `kill -9 <pid>`，进程退出后预留 250ms 排空输出管道。
  - 前台等待期间若回合取消，`ForegroundKillGuard` 立即终止整棵进程树并在 2.5s 内落定终态；前台等待超时转入后台时调用 `disarm()` 保留进程运行，待进程自然结束后由 `on_terminal` 投递 `bg_receipts` 回执。

---

## 四、工作区根目录解析、Shadow-Git 与 Git Worktree

- **工作区根目录解析顺序（ADR-0003，`effective_config.rs`）**：
  `workspaceCwd`（非空、非 `"/workspace"` 且目录存在） > `workspaceId`（查询 `WorkspaceStore`） > `workenv.host_path` > `default_dir`。
- **Shadow-Git 影子快照（[checkpoint.rs](../../core-rs/crates/mio-tools/src/checkpoint.rs)）**：
  - 快照元数据存于 `<data_dir>/checkpoints/index.db`，裸仓库存于 `<data_dir>/checkpoints/repos/<ws>.git`，使用临时 `GIT_INDEX_FILE` 依次执行 `add -A`、`write-tree`、`commit-tree`、`update-ref`，不改动用户工作区自身的 `.git/`。
  - 自动扫描 `> 5 MiB` 的大文件写入动态 `info/exclude`。该能力默认关闭（`autoCheckpoints = false`）；开启后每回合首次写入工作区前自动创建一次快照，执行恢复前也会预先创建 `pre_restore` 快照以支持回滚。
- **子代理 Git Worktree 隔离（[worktree.rs](../../core-rs/crates/mio-tools/src/worktree.rs)）**：
  - `agent_run(isolation="worktree")` 在 `<data_dir>/worktrees/<slug>` 下检出独立分支 `mio/subagent/<slug>`。
  - 子代理结束时自动检查 `status --short`、`diff --stat` 与 `commits_ahead`：无任何改动时自动删除 worktree 与临时分支；存在改动时保留目录并在回执中附上 diff 摘要。
