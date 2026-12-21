> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：11 件 `workenv_*` 工具与 3 件 `job_*` 工具（共 14 件）的入参契约、路径与沙箱护栏、Shell 前后台与特权轨逻辑、进程管理与 ComfyUI 脑裂边界

# 工作区文件、搜索、补丁、Shell 与后台作业工具（14 件）

本篇覆盖模型操作代码库与运行终端命令最核心的 14 件内置工具：`workenv` 组（11 件，7 `Core` + 4 `Deferred`）与 `job` 组（3 件 `Deferred`）。

核心源码：[workenv_files.rs](../../core-rs/crates/mio-tools/src/workenv_files.rs) · [workenv_priv.rs](../../core-rs/crates/mio-tools/src/workenv_priv.rs) · [workenv_validate.rs](../../core-rs/crates/mio-tools/src/workenv_validate.rs) · [search.rs](../../core-rs/crates/mio-tools/src/search.rs) · [search_priv.rs](../../core-rs/crates/mio-tools/src/search_priv.rs) · [patch_git.rs](../../core-rs/crates/mio-tools/src/patch_git.rs) · [patch_parser.rs](../../core-rs/crates/mio-tools/src/patch_parser.rs) · [shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [process.rs](../../core-rs/crates/mio-tools/src/process.rs) · [sandbox.rs](../../core-rs/crates/mio-tools/src/sandbox.rs) · [job_goal_tools.rs](../../core-rs/crates/mio-kernel/src/job_goal_tools.rs)

---

## 一、14 件工具元数据总览表

| # | 工具名 | 暴露层 | Access | Occupancy | Lock | 超时 | 改工作区 / 失效域 | 审批摘要 / 记住规则 |
|---:|---|---|---|---|---|---|---|---|
| 1 | `workenv_list_files` | **Core** | `Read` | `ForegroundParallel` | `None` | 120s | 否 / `[]` | 默认紧凑摘要 / 无 |
| 2 | `workenv_read_file` | **Core** | `Read` | `ForegroundParallel` | `None` | 120s | 否 / `[]` | 默认紧凑摘要 / 无 |
| 3 | `workenv_write_file` | **Core** | `Write` | `ForegroundExclusive` | `WorkspaceWrite` | 120s | **是** / `workenv,workspace` | `写入文件` / `追加写入文件` |
| 4 | `workenv_edit_file` | **Core** | `Write` | `ForegroundExclusive` | `WorkspaceWrite` | 120s | **是** / `workenv,workspace` | `编辑文件：{p}` |
| 5 | `workenv_delete_file` | Deferred | `Change` | `ForegroundExclusive` | `WorkspaceWrite` | 120s | **是** / `workenv,workspace` | `删除：{p}`（恒带高危警示） |
| 6 | `workenv_move_file` | Deferred | `Change` | `ForegroundExclusive` | `WorkspaceWrite` | 120s | **是** / `workenv,workspace` | `移动：{src} -> {dst}` |
| 7 | `workenv_glob` | **Core** | `Read` | `ForegroundParallel` | `None` | 120s | 否 / `[]` | 默认紧凑摘要 / 无 |
| 8 | `workenv_grep` | **Core** | `Read` | `ForegroundParallel` | `None` | 120s | 否 / `[]` | 默认紧凑摘要 / 无 |
| 9 | `workenv_apply_patch` | Deferred | `Write` | `ForegroundExclusive` | `WorkspaceWrite` | 120s | **是** / `workenv,workspace` | `summarize_patch_files`（列前 3 文件） |
| 10 | `workenv_shell` | **Core** | **`Shell`** | **`BackgroundCapable`** | `WorkspaceWrite` | **330s** | **是** / `[]` *(另发 `background_jobs`)* | 自定义摘要 + **`safe_shell_remember_pattern`** |
| 11 | `workenv_process` | Deferred | **`Write`** | `ForegroundExclusive` | `None` | **330s** | 否 / `[]` | 默认紧凑摘要（命中 `action`） |
| 12 | `job_list` | Deferred | `Read` | `ForegroundParallel` | `None` | 120s | 否 / `[]` | `job_list` |
| 13 | `job_output` | Deferred | `Read` | `ForegroundParallel` | `None` | 120s | 否 / `[]` | 默认紧凑摘要 |
| 14 | `job_cancel` | Deferred | `Change` | `ForegroundExclusive` | `None` | 120s | 否 / `[]` | `job_cancel（job_id）` |

---

## 二、统一路径限根、特权文件回退与受保护删除根

1. **安全限根 (`resolve_safe_path`)**：拒绝 `\0`、拒绝跨出 `workspace_root` 的 `..`、拒绝绝对路径/盘符前缀；经 `verify_contained_under_root` 沿目标向上找最近存在祖先并 `canonicalize`，悬空符号链接或规范化逃逸一律 Fail-Closed 拒绝。
2. **跨 UID 特权文件桥 (`resolve_tool_path` + `active_privileged`)**：
   - **`SandboxMode::Strict` 下恒关闭**（绝不放行绝对路径或特权回退）。
   - 非严格沙箱且注入 Android Shizuku/Root `PrivilegedFileBackend` 时：绝对路径放行（仅检 `\0`）；文件/搜索工具优先走零开销 `std::fs`，仅本地 IO 报错（或扫描零文件且遇权限错）时透明回退特权通道。
3. **受保护删除根 (`is_protected_delete_root`)**：硬拦截删除 `workspace_root` 本身、无父目录根、含 `..` 段、Windows 盘符根 `X:`、以及 Unix/Android 关键系统目录（`/`, `/system`, `/vendor`, `/product`, `/data`, `/data/data`, `/data/user`, `/data/user/0`, `/proc`, `/dev`, `/sys`, `/etc`, `/sdcard`, `/storage`, `/storage/emulated`, `/storage/emulated/0`）。
4. **`workenv_validate.rs` 的职责定位**：不直接由 AI 工具调用，而是给宿主机工作区注册与 HTTP 文件浏览路由前置拦截 UNC/设备路径/`file://`/ADS 以及禁止把 Mio 自身的 `data_dir` 注册为工作区。

---

## 三、文件读写、补丁与搜索工具（9 件 `workenv_*`）

### 1. `workenv_list_files`
- **参数**：`path?: string`（默认工作区根 `""`）。
- **逻辑**：`fs::read_dir` 遍历，目录优先、同类按路径字典序升序，**硬截断 `500` 条**；单条目 IO 错累加 `io_errors` 在末尾提示，全错回退特权 `list_dir(path, 501)`。

### 2. `workenv_read_file`
- **参数**：`path*: string`, `offset?: int`（1-based，`0`/负视同 `None`）, `limit?: int`（启用分页时默认 `400` 行）。
- **硬上限**：单次输出 `512 KiB`、单行原始读缓冲 `64 KiB`（防无换行大文件 OOM）、单行展示 `4,000` 字符。
- **双路径**：
  - 传了 `offset` 或 `limit` → `BufReader` 逐行流式读，带 `{line_no}: ` 行号，扫完文件以给精确总行数；
  - 两者均省 → `take(512 KiB + 1)` 整文件直读（不带行号），超限提示用 `offset`/`limit` 分段。
  - 特权回退先拉最多 `512 KiB` 字节再内存切片（无法翻读前 512 KiB 之后的行）。

### 3. `workenv_write_file`
- **参数**：`path*: string`, `content*: string`（允许空串，硬上限 **`2 MiB`**）, `append?: bool = false`。
- **逻辑**：自动 `create_dir_all(parent)`；本地路径 `fs::write` / `OpenOptions::append` 直接写盘（非 temp+rename 原子写）；特权追加走防截断护栏（预读校验 `total <= 2 MiB && bytes.len() == total`，仅 `NotFound` 视作空文件，拼接总长仍限 `2 MiB`）。

### 4. `workenv_edit_file`
- **参数**：`path*: string`, `old_string*: string`（禁空串）, `new_string*: string`（可空）, `replace_all?: bool = false`。
- **逻辑**：本地流式读 `<= 2 MiB` 且严格 UTF-8；计数匹配必须 `== 1`（`replace_all=false`）或 `>= 1`（`replace_all=true`）；替换后校验 `<= 2 MiB` 写回。*(细节差异：特权回退分支用 `from_utf8_lossy` 且未二次复检替换后是否超 `2 MiB`。)*

### 5. `workenv_delete_file`
- **参数**：`path*: string`。
- **逻辑**：先过 `is_protected_delete_root`；再 `symlink_metadata`（**绝不跟随符号链接**）：
  - 符号链接/NTFS Junction 只删链接本身（Windows 先 `remove_file` 失败再 `remove_dir`），绝不清空目标目录；
  - 普通目录 `remove_dir_all`，普通文件 `remove_file`；失败回退特权 `delete_path`。

### 6. `workenv_move_file`
- **参数**：`source*: string`, `destination*: string`。
- **逻辑**：若目标已存在（`symlink_metadata` 命中）直接返回拒绝覆盖错误（**不回退特权**）；自动建目标父目录后 `fs::rename`（跨挂载点无 copy+delete 回退）。

### 7. `workenv_glob`
- **参数**：`pattern*: string`（不含 `/` 自动前缀 `**/`）, `path?: string`, `hidden?: bool = false`, `no_ignore?: bool = false`, `head_limit?: int = 200` (`1..1000`), `offset?: int = 0`。
- **逻辑**：`ignore::WalkBuilder`（**始终跳过 `.git`**），每 64 项查 `ctx.cancel`，触及 **`200,000` 遍历文件**或 **`50,000` 命中**提前终止；按 `mtime` 降序 + 路径字典序分页；本地无文件且遇权限错回退特权 BFS（上限 400 目录 / 1000 命中，不含 `.gitignore`）。

### 8. `workenv_grep`
- **参数**：`pattern*: string`（≤ `2048` 字节）, `path?`, `glob?`, `type?`（18 组白名单，如 `rs`/`kt`/`ts`/`py`/`json`/`md` 等）, `ignore_case?`/`case_insensitive?`, `fixed_strings?`, `multiline?`, `hidden?`, `no_ignore?`, `output_mode?` (`content`/`files_with_matches`/`count`), `context?`/`context_before?`/`context_after?`（≤ `10`）, `show_line_numbers? = true`, `head_limit? = 200` (`1..1000`), `offset? = 0`。
- **逻辑**：正则编译防 ReDoS（`size_limit = dfa_size_limit = 1 MiB`）；收集封顶 `HARD_CAP = 1000`（`offset >= 1000` 恒空）；单文件模式跳过 `type`/`glob`；跳过 `> 16 MiB` 文件、前 512B 含 NUL 的二进制与非 UTF-8 文件；每行截断 **`500` 字符**；特权回退上限 400 目录 / 2000 文件 / 单文件 `2 MiB`。

### 9. `workenv_apply_patch`
- **参数**：`patch*: string`。
- **两阶段原子回滚逻辑**：
  - **格式支持**：自动识别 Codex 格式（`*** Begin Patch` / `*** Add|Delete|Update File` / `*** Move to:`）与标准 Unified Diff（防误把删除的 `-- comment` 当新文件头）。
  - **阶段 1（全内存虚拟演算，绝不提前触盘）**：维护 `virtual_fs` 支持单补丁内对同一文件连续修改/移动后再改；三级阶梯 Hunk 定位（精确行 → ±20 行内 `Exact`/`TrimEnd`/`Trim` → 全文件唯一匹配，模糊多匹配直接整批拒收）；单文件硬上限 `2 MiB`（注意会统一 LF 换行）。
  - **阶段 2（原字节备份 + 逆序回滚）**：改写/删除前读取原始字节备份（支持二进制目标恢复，>2 MiB 拒绝）；任一步失败立即按 `backups.iter().rev()` 沿原通道（本地或特权）全量回滚保持工作区原状。

---

## 四、Shell 执行与后台进程 / 作业联动（5 件）

### 10. `workenv_shell`（核心混合前后台工具）
- **参数**（`#[serde(deny_unknown_fields)]`）：
  - `command*: string`、`description?: string`（审批截 48 字）、`cwd?: string`（仅非严格沙箱且特权 `adb`/`root` 放行绝对路径，其余 `resolve_safe_path`）；
  - `wait_seconds?: int`（`0`/省略 = `30`，上限 **`300`**）；
  - `run_in_background?: bool = false`、`daemon?: bool = false`（`true` 隐含 `run_in_background=true` 且 `silent=true`）；
  - `target?: "auto" | "native" | "sandbox" | "container" | "adb" | "root"`（未知值直接 Fail-Closed 报错）。
- **四条执行轨**：
  1. **`sandbox`（`SandboxMode::Strict` 强制锁定，忽略任何越轨 `target`）**：必须经已注入 `SandboxExecutor`（无则报错）。
  2. **`container`**：必须存在 `ctx.workenv_id`，走容器执行器。
  3. **`adb` / `root`（仅非严格沙箱）**：走 `exec_privileged_cancellable`（1..300s 可取消），**不进入 `ProcessManager`，忽略 `run_in_background`/`daemon`，绝不转后台**。
  4. **`native`**：Windows 用 `OnceLock` 解析绝对路径 `pwsh.exe` → `powershell.exe`（防 CWD 劫持、`CREATE_NO_WINDOW`、`-NoProfile -NonInteractive` + UTF-8），Unix 用 `sh -c` 并设 `process_group(0)` 方便整树强杀。
- **托管容量、缓冲与前后台切换闭环**：
  - 持锁原子预占槽位（单会话运行上限 **`16`**、全局上限 **`32`**，已结束历史每会话保留 `30` 条）；
  - `stdout`/`stderr` 经 `Utf8StreamDecoder` 汇入单一 **`4 MiB` 环形 `OutputBuffer`**（淘汰头部字节累加单调 `base_offset`）；
  - 前台等待期间挂载 **`ForegroundKillGuard`**：
    - 用户取消 (`ctx.cancel`) → 立即强杀整树（Win `taskkill /T /F`；Unix `pkill`/`kill -9 -pgid`）并最多等 2.5s 落定终态（严守外层 3s 取消宽限）；
    - 正常退出或 `wait_seconds` 到期 → **`fg_guard.disarm()` 绝不杀进程**；
    - 若仍运行：原子置 `backgrounded = true`，带尾部 8,000 字符返回 `with_background_job(proc_id)` → 卡片落 **`BACKGROUNDED`** 释放前台；退出后经 `bg_receipts` 原地回填终态，且 `!daemon` 时投递 `bgjob:<id>` 回执唤醒会话；
    - Windows PS 5.1 非零退出若命中 `&&`/`||` 语法错，自动附加 `;` 自纠提示。
- **唯一记住规则（`safe_shell_remember_pattern`）**：仅对 `auto`/`native`/`sandbox`/`container` 生效（`adb`/`root` 永不记住）；拒收换行、串联 `&&`/`||`、替换 `$(`/`${`、元字符 `; | > < & ^`、前置赋值 `=`、路径斜杠以及 130+ 高危/解释器/构建/联网动词（`rm`/`sudo`/`sh`/`python`/`node`/`git`/`curl`/`cargo` 等），仅允许单一安全动词生成 `shell:<target>:<verb>`。

### 11. `workenv_process`（Shell 进程精细交互工具）
- **参数**：`action*: "list" | "read" | "input" | "stop"`, `process_id?`, `offset? = 0`, `tail_chars?` (≤ `20,000`, 优先), `limit? = 8000` (≤ `20,000`), `input?` (自动补 `\n`), `signal?: "ctrl_c" | "eof"`。
- **重要边界**：
  - `access = Write`（即使 `list`/`read` 在 `PLAN` 也被拒、`GUARDED` 需审批）；
  - `signal = "ctrl_c"` 直接调 `manager.stop()` **强杀整树**（并非发送 `0x03`）；`signal = "eof"` 关闭 `stdin_tx`；`stop` 对已停/终态幂等返回成功。

### 12～14. `job_list` / `job_output` / `job_cancel`（统一后台作业三件套）
- **`job_list`**（无参，`Read`）：按固定顺序聚合当前会话 Shell + Video + ComfyUI（`is_media_owner_visible`），展示前 20 条及总运行数。
- **`job_output`**（`job_id*`, `offset?`, `limit?=8000 (1..20000)`, `tail_chars? (1..20000)`, `wait_seconds?=0 (0..60)`，`Read`）：
  - 路由 1（Shell）：支持 `wait_seconds` 150ms 可取消轮询等待 + 字节/尾部切片读取；
  - 路由 2（Video：`CreationProfileStore::get_video_task`）& 路由 3（ComfyUI：`CreationProfileStore::get_comfy_job`）：忽略分页与 `wait_seconds`，返回状态与详情。
- **`job_cancel`**（`job_id*`，`#[serde(deny_unknown_fields)]`，`Change`）：
  - Shell：`ProcessManager::stop` 强杀整树（幂等）；
  - Video：`stop_video_task` 仅停本地轮询并置 `PAUSED`（**不取消远端 API**，且当前不广播 `VIDEO_GEN` 故原工具卡不会自动变 `CANCELLED`）；
  - ComfyUI：运行中直接报错「不支持取消」。

> [!WARNING]
> **已知 ComfyUI 双存储脑裂缺口**：AI 调 `generate_image_advanced` 会把任务写入 `CreationService`（`creation_tasks.json`），而 `job_list` / `job_output` / `job_cancel` 与 `/api/v1/background-jobs` **只查 `CreationProfileStore::list_comfy_jobs()`**，导致 AI 发起的 ComfyUI 任务在 `job_*` 中不可见（需改用 `get_image_task` 查询）。
