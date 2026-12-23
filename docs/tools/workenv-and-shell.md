> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：11 件 `workenv_*` 与 3 件 `job_*` 工具的参数契约、路径沙箱、Shell 前后台切换及进程作业管理逻辑

# 工作区文件、搜索、补丁、Shell 与后台作业工具（14 件）

本文档说明用于读写工作区、检索代码、应用补丁及管理终端进程的 14 件内置工具，包含 `workenv` 组（11 件：7 件 `Core`、4 件 `Deferred`）与 `job` 组（3 件 `Deferred`）。

相关源码：[workenv_files.rs](../../core-rs/crates/mio-tools/src/workenv_files.rs) · [workenv_priv.rs](../../core-rs/crates/mio-tools/src/workenv_priv.rs) · [workenv_validate.rs](../../core-rs/crates/mio-tools/src/workenv_validate.rs) · [search.rs](../../core-rs/crates/mio-tools/src/search.rs) · [search_priv.rs](../../core-rs/crates/mio-tools/src/search_priv.rs) · [patch_git.rs](../../core-rs/crates/mio-tools/src/patch_git.rs) · [patch_parser.rs](../../core-rs/crates/mio-tools/src/patch_parser.rs) · [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [sandbox.rs](../../core-rs/crates/mio-tools/src/sandbox.rs) · [job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs)

---

## 一、14 件工具元数据总览

| # | 工具名 | 暴露层 | Access | Occupancy | Lock | 超时 | 改工作区 / 失效域 | 审批摘要与记住规则 |
|---:|---|---|---|---|---|---|---|---|
| 1 | `workenv_list_files` | `Core` | `Read` | `ForegroundParallel` | `None` | 120s | 否 / `[]` | 默认紧凑摘要 / 无 |
| 2 | `workenv_read_file` | `Core` | `Read` | `ForegroundParallel` | `None` | 120s | 否 / `[]` | 默认紧凑摘要 / 无 |
| 3 | `workenv_write_file` | `Core` | `Write` | `ForegroundExclusive` | `WorkspaceWrite` | 120s | 是 / `workenv,workspace` | `写入文件` 或 `追加写入文件` |
| 4 | `workenv_edit_file` | `Core` | `Write` | `ForegroundExclusive` | `WorkspaceWrite` | 120s | 是 / `workenv,workspace` | `编辑文件：{p}` |
| 5 | `workenv_delete_file` | `Deferred` | `Change` | `ForegroundExclusive` | `WorkspaceWrite` | 120s | 是 / `workenv,workspace` | `删除：{p}`（附带高危提示） |
| 6 | `workenv_move_file` | `Deferred` | `Change` | `ForegroundExclusive` | `WorkspaceWrite` | 120s | 是 / `workenv,workspace` | `移动：{src} -> {dst}` |
| 7 | `workenv_glob` | `Core` | `Read` | `ForegroundParallel` | `None` | 120s | 否 / `[]` | 默认紧凑摘要 / 无 |
| 8 | `workenv_grep` | `Core` | `Read` | `ForegroundParallel` | `None` | 120s | 否 / `[]` | 默认紧凑摘要 / 无 |
| 9 | `workenv_apply_patch` | `Deferred` | `Write` | `ForegroundExclusive` | `WorkspaceWrite` | 120s | 是 / `workenv,workspace` | `summarize_patch_files`（列前 3 个文件） |
| 10 | `workenv_shell` | `Core` | `Shell` | `BackgroundCapable` | `WorkspaceWrite` | 330s | 是 / `[]`（另发 `background_jobs`） | 自定义摘要 + `safe_shell_remember_pattern` |
| 11 | `workenv_process` | `Deferred` | `Write` | `ForegroundExclusive` | `None` | 330s | 否 / `[]` | 默认紧凑摘要（含 `action`） |
| 12 | `job_list` | `Deferred` | `Read` | `ForegroundParallel` | `None` | 120s | 否 / `[]` | `job_list` |
| 13 | `job_output` | `Deferred` | `Read` | `ForegroundParallel` | `None` | 120s | 否 / `[]` | 默认紧凑摘要 |
| 14 | `job_cancel` | `Deferred` | `Change` | `ForegroundExclusive` | `None` | 120s | 否 / `[]` | `job_cancel（job_id）` |

---

## 二、路径边界、特权回退与删除保护

- **工作区路径限制（`resolve_safe_path`）**：拒绝 `\0`、跨出 `workspace_root` 的 `..`、绝对路径与盘符前缀；通过 `verify_contained_under_root` 向上查找最近已存在祖先目录并执行 `canonicalize`，悬空符号链接或规范化后越界的路径均按失败拒绝。
- **跨 UID 特权文件回退（`resolve_tool_path` + `active_privileged`）**：
  - `SandboxMode::Strict` 下固定关闭，不放行绝对路径或特权回退。
  - 非严格沙箱且注入 Android Shizuku/Root `PrivilegedFileBackend` 时允许传入绝对路径（仍校验 `\0`）；文件与搜索工具优先走本地 `std::fs`，仅在本地 IO 报错（或扫描 0 文件且遇到权限错误）时回退至特权通道。
- **受保护删除根（`is_protected_delete_root`）**：拦截删除 `workspace_root` 自身、无父目录根、包含 `..` 段、Windows 盘符根 `X:`，以及 Unix/Android 关键系统目录（`/`、`/system`、`/vendor`、`/product`、`/data`、`/data/data`、`/data/user`、`/data/user/0`、`/proc`、`/dev`、`/sys`、`/etc`、`/sdcard`、`/storage`、`/storage/emulated`、`/storage/emulated/0`）。
- **工作区注册校验（`workenv_validate.rs`）**：供宿主机工作区注册与 HTTP 文件浏览路由前置调用，用于拦截 UNC 路径、设备路径、`file://`、NTFS ADS，以及将 Mio 自身 `data_dir` 注册为工作区的请求。

---

## 三、文件读写、搜索与补丁工具（9 件）

### 1. `workenv_list_files`

- **参数**：`path?: string`（默认为工作区根目录 `""`）。
- **行为**：通过 `fs::read_dir` 遍历，目录优先、同类按路径字典序升序排列，最多返回 `500` 条；单条 IO 错误计入 `io_errors` 并在末尾提示，全部失败时回退特权 `list_dir(path, 501)`。

### 2. `workenv_read_file`

- **参数**：`path*: string`，`offset?: int`（1-based，`0` 或负数视同未传），`limit?: int`（分页模式下默认 `400` 行）。
- **容量限制**：单次输出上限 `512 KiB`，单行原始读取缓冲上限 `64 KiB`（避免无换行大文件耗尽内存），单行展示截断为 `4,000` 字符。
- **读取路径**：
  - 传入 `offset` 或 `limit` 时，使用 `BufReader` 逐行流式读取，附带 `{line_no}: ` 行号并统计总行数。
  - 两者均未传时，使用 `take(512 KiB + 1)` 直接读取整文件（不带行号），超限时提示改用 `offset`/`limit` 分段读取。
  - 特权回退路径先拉取最多 `512 KiB` 字节再在内存中按行切片，因此无法读取前 `512 KiB` 之后的内容。

### 3. `workenv_write_file`

- **参数**：`path*: string`，`content*: string`（允许空字符串，上限 `2 MiB`），`append?: bool = false`。
- **行为**：自动执行 `create_dir_all(parent)`；本地路径直接调用 `fs::write` 或 `OpenOptions::append` 写盘（不使用临时文件 rename）。特权追加模式会先预读校验原文件 `total <= 2 MiB && bytes.len() == total`（仅 `NotFound` 视为空文件），拼接后总长度上限仍为 `2 MiB`。

### 4. `workenv_edit_file`

- **参数**：`path*: string`，`old_string*: string`（不可为空），`new_string*: string`（可为空），`replace_all?: bool = false`。
- **行为**：本地路径读取不超过 `2 MiB` 的有效 UTF-8 文件；当 `replace_all=false` 时要求匹配次数恰好为 `1`，`replace_all=true` 时要求 `>= 1`；替换后校验总大小 `<= 2 MiB` 再写回。
- **已知差异**：特权回退分支使用 `from_utf8_lossy` 解码，且替换后未二次复检是否超过 `2 MiB`。

### 5. `workenv_delete_file`

- **参数**：`path*: string`。
- **行为**：先通过 `is_protected_delete_root` 检查，再读取 `symlink_metadata`（不跟随符号链接）：
  - 符号链接或 NTFS Junction 仅删除链接本身（Windows 下先尝试 `remove_file`，失败再调 `remove_dir`），不递归清空目标目录。
  - 普通目录调用 `remove_dir_all`，普通文件调用 `remove_file`；本地删除失败时回退特权 `delete_path`。

### 6. `workenv_move_file`

- **参数**：`source*: string`，`destination*: string`。
- **行为**：若目标路径已存在（`symlink_metadata` 命中）直接报错拒绝覆盖，不回退特权通道；目标不存在时自动创建父目录并调用 `fs::rename`（跨挂载点无 copy+delete 回退）。

### 7. `workenv_glob`

- **参数**：`pattern*: string`（不含 `/` 时自动补 `**/` 前缀），`path?: string`，`hidden?: bool = false`，`no_ignore?: bool = false`，`head_limit?: int = 200`（`1..1000`），`offset?: int = 0`。
- **行为**：使用 `ignore::WalkBuilder` 遍历（始终跳过 `.git`），每 64 项检查 `ctx.cancel`，扫描满 `200,000` 个文件或命中满 `50,000` 条时提前停止；结果按 `mtime` 降序加路径字典序分页。本地扫描 0 文件且遇到权限错误时回退特权 BFS（上限 400 目录 / 1,000 命中，不解析 `.gitignore`）。

### 8. `workenv_grep`

- **参数**：`pattern*: string`（`<= 2048` 字节），`path?`，`glob?`，`type?`（18 类扩展名白名单，如 `rs`、`kt`、`ts`、`py`、`json`、`md` 等），`ignore_case?` / `case_insensitive?`，`fixed_strings?`，`multiline?`，`hidden?`，`no_ignore?`，`output_mode?`（`content` / `files_with_matches` / `count`），`context?` / `context_before?` / `context_after?`（`<= 10`），`show_line_numbers? = true`，`head_limit? = 200`（`1..1000`），`offset? = 0`。
- **行为**：
  - 正则编译限制 `size_limit = dfa_size_limit = 1 MiB` 防止 ReDoS；结果集封顶 `HARD_CAP = 1000`（`offset >= 1000` 返回空）。
  - 单文件模式下忽略 `type` 与 `glob`；自动跳过 `> 16 MiB` 的文件、前 512 字节含 NUL 的二进制文件及非 UTF-8 文件；单行输出截断为 `500` 字符。
  - 特权回退模式上限为 400 目录、2,000 文件、单文件 `2 MiB`。

### 9. `workenv_apply_patch`

- **参数**：`patch*: string`。
- **格式支持**：自动识别 Codex 补丁格式（`*** Begin Patch` / `*** Add|Delete|Update File` / `*** Move to:`）与标准 Unified Diff（避免将删除行 `-- comment` 误判为文件头）。
- **两阶段执行与回滚**：
  1. **内存虚拟演练**：在 `virtual_fs` 中完成全部变更推演，支持同一补丁内对单文件连续修改或移动后再修改；Hunk 按“精确行号 → ±20 行内 `Exact`/`TrimEnd`/`Trim` → 全文件唯一匹配”三级定位，出现多处模糊匹配时整批拒绝；单文件上限 `2 MiB`（写回时统一转为 LF 换行）。
  2. **原字节备份与逆序回滚**：落盘修改或删除前先读取目标原始字节备份（支持恢复二进制文件，超过 `2 MiB` 拒绝）；任一步写盘失败时按 `backups.iter().rev()` 沿原通道（本地或特权）逆序恢复已改文件。

---

## 四、Shell 执行与后台作业管理（5 件）

### 10. `workenv_shell`

- **参数**（`#[serde(deny_unknown_fields)]`）：
  - `command*: string`，`description?: string`（审批摘要截取前 48 字），`cwd?: string`（仅非严格沙箱下的 `adb`/`root` 放行绝对路径，其余走 `resolve_safe_path`）。
  - `wait_seconds?: int`（传 `0` 或省略时默认 `30`，上限 `300`）。
  - `run_in_background?: bool = false`，`daemon?: bool = false`（设为 `true` 时隐含 `run_in_background=true` 且 `silent=true`）。
  - `target?: "auto" | "native" | "sandbox" | "container" | "adb" | "root"`（未知枚举值直接报错）。
- **四条执行通道**：
  1. `sandbox`：`SandboxMode::Strict` 下固定锁定此通道（忽略其他 `target`），要求宿主机已注入 `SandboxExecutor`。
  2. `container`：要求会话存在 `ctx.workenv_id`，交由容器执行器运行。
  3. `adb` / `root`：仅非严格沙箱可用，调用 `exec_privileged_cancellable`（1..300s 可取消），不进入 `ProcessManager`，忽略 `run_in_background` 与 `daemon`，不支持转后台。
  4. `native`：Windows 下通过 `OnceLock` 解析绝对路径 `pwsh.exe` 或 `powershell.exe`（防 CWD 劫持，带 `CREATE_NO_WINDOW`、`-NoProfile -NonInteractive` 与 UTF-8 编码）；Unix 下调用 `sh -c` 并设置 `process_group(0)` 以便按进程组终止。
- **进程托管与前后台切换**：
  - 持锁预占运行槽位：单会话并发上限 `16`，全局并发上限 `32`，已结束进程历史每会话保留 `30` 条。
  - `stdout` 与 `stderr` 经 `Utf8StreamDecoder` 写入共享 `4 MiB` 环形 `OutputBuffer`，头部淘汰字节计入单调递增的 `base_offset`。
  - 前台等待期间挂载 `ForegroundKillGuard`：若收到用户取消（`ctx.cancel`），立即终止整棵进程树（Windows `taskkill /T /F`，Unix `pkill`/`kill -9 -pgid`）并最多等待 2.5s 落定终态（配合外层 3s 取消宽限期）。
  - 进程自然退出或 `wait_seconds` 到期时调用 `fg_guard.disarm()` 保留进程：若仍在运行，置 `backgrounded = true`，附带尾部 `8,000` 字符返回 `with_background_job(proc_id)`，卡片转为 `BACKGROUNDED` 并释放前台；进程结束后经 `bg_receipts` 回填卡片，非 `daemon` 作业同时投递 `bgjob:<id>` 回执唤醒会话。
  - Windows PowerShell 5.1 非零退出且输出命中 `&&` / `||` 语法错误时，自动附加改用 `;` 的提示。
- **审批记住规则（`safe_shell_remember_pattern`）**：仅适用于 `auto`、`native`、`sandbox`、`container`（`adb`/`root` 不生成记住规则）；拒绝包含换行、`&&`/`||`、`$(`/`${`、元字符 `; | > < & ^`、前置变量赋值 `=`、路径斜杠，或命中 130+ 高危/解释器/构建/网络命令（如 `rm`、`sudo`、`sh`、`python`、`node`、`git`、`curl`、`cargo` 等）的命令，仅对单一安全动词生成 `shell:<target>:<verb>`。

### 11. `workenv_process`

- **参数**：`action*: "list" | "read" | "input" | "stop"`，`process_id?`，`offset? = 0`，`tail_chars?`（`<= 20,000`，优先于 `offset`），`limit? = 8000`（`<= 20,000`），`input?`（自动补 `\n`），`signal?: "ctrl_c" | "eof"`。
- **行为与边界**：
  - `access` 固定为 `Write`，因此在 `PLAN` 模式下连 `list`/`read` 也会被拒，在 `GUARDED` 模式下需审批。
  - `signal = "ctrl_c"` 直接调用 `manager.stop()` 终止整棵进程树（并非向 stdin 写入 `0x03`）；`signal = "eof"` 关闭 `stdin_tx`；`stop` 对已结束进程幂等返回成功。

### 12～14. `job_list` / `job_output` / `job_cancel`

- **`job_list`**（无参，`Read`）：按固定顺序汇总当前会话可见的 Shell、Video 与 ComfyUI 作业（按 `is_media_owner_visible` 过滤），展示前 20 条记录与当前运行总数。
- **`job_output`**（`job_id*`，`offset?`，`limit?=8000 (1..20000)`，`tail_chars? (1..20000)`，`wait_seconds?=0 (0..60)`，`Read`）：
  - Shell 作业：支持 `wait_seconds`（150ms 间隔可取消轮询）以及按字节偏移或尾部字符数切片读取。
  - Video（`CreationProfileStore::get_video_task`）与 ComfyUI（`CreationProfileStore::get_comfy_job`）：忽略分页与 `wait_seconds`，直接返回任务状态与产出摘要。
- **`job_cancel`**（`job_id*`，`#[serde(deny_unknown_fields)]`，`Change`）：
  - Shell 作业：调用 `ProcessManager::stop` 终止进程树（幂等）。
  - Video 作业：调用 `stop_video_task` 停止本地轮询并置为 `PAUSED`，不向远端 API 发取消请求，且当前不广播 `VIDEO_GEN` 事件，原工具卡片不会自动变为 `CANCELLED`。
  - ComfyUI 作业：运行中调用会直接返回「不支持取消」错误。

> [!WARNING]
> **已知双存储未打通问题**：模型调用 `generate_image_advanced` 时任务写入 `CreationService`（`creation_tasks.json`），而 `job_list`、`job_output`、`job_cancel` 及 `/api/v1/background-jobs` 仅查询 `CreationProfileStore::list_comfy_jobs()`，因此模型发起的 ComfyUI 任务不会出现在 `job_*` 中，需通过 `get_image_task` 查询。
