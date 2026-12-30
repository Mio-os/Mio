---
trigger: model_decision
description: 编写、修改或审查 Mio Rust 后端（core/）代码时必须遵循的架构、安全边界、跨平台与并发红线。
---

# Mio Rust 核心红线（`core/`）

## 架构与跨平台边界
- `core/crates/*` 保持无头零 OS 业务特判，宿主机能力全部在 `core/platforms/{android,desktop,windows}/` 实现并经 `PlatformAdapters` 注入。
- OS 错误码（`raw_os_error`）与路径语义必须用 `#[cfg(unix)]` / `#[cfg(windows)]` 显式隔离，严禁裸数字魔数：注意 Unix `Path::new("/").is_absolute()` 差异；跨分区 EXDEV 回退必须区分 `#[cfg(unix)] Some(18)` 与 `#[cfg(windows)] Some(17)`（严防 Linux `errno 17 = EEXIST` 与 Windows `17 = EXDEV` 混淆导致误覆盖/误删已有目标），且 EXDEV 回退落地须用独占创建防竞态覆写。
- 敌对路径边界须 Fail-Closed 拒绝：`\0` NUL 字节路径、`dotfile` 隐藏敏感路径、Windows 大小写等价绕过、Windows 尾随 `.`/空格（如 `SKILL.md.`）。

## 安全咽喉、软链与删移保护
- **唯一路径与权限咽喉**：所有文件读写删移、搜索与交付工具（含 `present`、`patch_git`、`search*`、`workenv_*`、`shell_tools`、`code_exec`、`plugin_host_tools`）一律走统一路径解析与权限网关，严禁任何工具在 `SandboxMode::Off` 下自写 `if is_absolute()` 或 `file://` 旁路。
- **软链分离与单次读-验**：读/写校验最终目标在围栏内并防内部软链逃逸，采用单次读-验防 TOCTOU；删除/移动必须不跟随末段软链（仅解链自身，绝不 `remove_dir_all` 指向目标）；根目录本身为悬空软链时 Fail-Closed。
- **删移双保护与别名覆盖**：`move` 必须同时保护 `src` 与 `dst`；删移保护须拦截目标自身及其作为工作区/已授权根的**严格祖先目录**，完整覆盖 Android 挂载别名（`/storage/emulated/0`、`/sdcard`、`/mnt/user/0/primary`、`/data/media/0`）。

## 权限、配置、技能、MCP 与记忆边界
- **`Tool::effective_access(&args)` 三入口一致**：主 Runner、`code_exec` 与 `plugin_host_tools` 权限判定必须完全一致，且对非法参数 Fail-Closed。
- **配置、Hook 与工具准入**：`config_patch(..., reset=true)` 必须保留全部 `BLOCKED_CONFIG_SECURITY_KEYS`；未绑定会话的空 `workspaceId` 不得被 `session_config` 补丁/重置静默改写成 `"default"`；会话 `localTools` 白名单不可被技能 `owner_group` 或 `ToolRevealRegistry` 绕过；`ToolBefore` Hook 将参数改写为非 `Object` 时必须安全阻断或一致生效，严禁蒙蔽下游 Hook 却仍执行原始参数。
- **零信任技能与反洗白**：信任接口拒绝空/缺失 `sha256`，不得静默跳过整包指纹校验；信任键必须核验 `canonicalize(ws.path) == canonicalize(workspace_root)`；整包哈希与遍历严禁跳过同名 `.tmp` 子目录且设总字节上限防 DoS；必须维持反洗白闭环（拦截借读+删+重写/改名/写 `local` 绕过信任审计）与审批提示透明度。
- **MCP 与 XML 边界转义**：强制核验 MCP URI 归属防跨服劫持与保留前缀冲突；注入提示词的 `<available_skills>`、`<memory_index>` 等节点内容必须转义闭合标签防 XML 边界逃逸。
- **记忆双作用域与 CAS**：记忆自动抽取在无 `ws_id` 时严禁将 `workspace` 作用域写入 `global`；必须执行注入预算封顶与 `delete` 乐观锁 CAS 校验。

## 异步并发与代码卫生（配合 `hygieneGate`）
- 禁止在 Tokio 异步工作线程直接调用同步阻塞 JNI（`call_bridge_sync`）或大目录扫盘/哈希，须包入 `tokio::task::spawn_blocking`。
- `code_exec` 及子进程必须防并发绕过资源锁、防超时残留孤儿子进程，并避免热路径 O(N) `canonicalize` 风暴。
- 子进程严禁丢弃 `stderr`（H3）；生产代码禁止裸 `reqwest::Client::new()`（H8）、无界通道（H12）、裸 Windows Shell（H13）、生产直接写系统 temp dir（H5）。

## 零信任输入、流式容错与测试卫生
- 敌对路径追加拦截 `.`/`..` 分段穿越、Windows NTFS 备用数据流（`:`）与保留设备名；外部网页/插件/归档内容统一视为非信任数据，严禁直拼系统提示词或 Shell 命令。
- 工具大输出溢出（spill）与流式 SSE 增量解码必须保留可控头尾截断与断流恢复，不得因单个畸形分片击穿整条会话流。
- 单元测试严禁调用 `unsafe { std::env::set_var(...) }` 污染并发进程全局环境（应经显式参数或测试隔离配置注入）；复杂结构对比优先用整对象深相等（如 `pretty_assertions::assert_eq!`）。
