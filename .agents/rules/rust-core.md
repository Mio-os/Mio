---
trigger: model_decision
description: 编写、修改或审查 Mio Rust 后端（core-rs/）代码时必须遵循的架构、安全边界与并发红线。
---

# Mio Rust 核心红线（`core-rs/`）

## 架构与平台边界
- `core-rs/crates/*` 保持无头零 OS 业务特判，宿主机能力全部在 `core-rs/platforms/{android,desktop,windows}/` 实现并经 `PlatformAdapters` 注入。
- 涉及 OS 错误码（`raw_os_error`）或平台路径语义（如 Unix `/` 绝对路径、Windows 尾随 `.`/空格）必须用 `#[cfg(unix)]` / `#[cfg(windows)]` 显式隔离，严禁混写裸数字魔数。

## 安全咽喉与防旁路
- **唯一路径网关**：所有文件读写删移与交付工具（含 `present`、`patch_git`、搜索等）一律走统一路径解析网关，禁止任何工具在 `SandboxMode::Off` 下自写 `if is_absolute()` 旁路。
- **软链跟随与不跟随分离**：读/写校验最终目标在围栏内；删除/移动必须不跟随末段软链（仅解链自身，绝不 `remove_dir_all` 指向目标）；根目录本身为悬空软链时 Fail-Closed。
- **删移根保护**：保护检查必须拦截目标自身及其作为工作区/已授权根的**严格祖先目录**，覆盖 Android 挂载别名（`/storage/emulated/0`、`/sdcard`、`/mnt/user/0/primary`、`/data/media/0`）。
- **信任与配置边界**：
  - 信任接口拒绝空/缺失 `sha256`，不得静默跳过整包指纹校验；信任键必须核验 `canonicalize(ws.path) == canonicalize(workspace_root)`；
  - `config_patch` 重置操作必须保留 `BLOCKED_CONFIG_SECURITY_KEYS`；未绑定会话的空 `workspaceId` 不得被 `session_config` 补丁静默改写成 `"default"`；
  - 会话 `localTools` 准入不可被技能 `owner_group` 绕过；
  - 技能整包哈希与遍历严禁跳过同名 `.tmp` 子目录，且必须设置总字节上限防 DoS。

## 异步与代码卫生（配合 `hygieneGate`）
- 禁止在 Tokio 异步工作线程直接调用同步阻塞 JNI（`call_bridge_sync`）或大目录扫盘/哈希，须包入 `tokio::task::spawn_blocking`。
- 子进程严禁丢弃 `stderr`（H3）；生产代码禁止裸 `reqwest::Client::new()`（H8）、无界通道（H12）、裸 Windows Shell（H13）、生产直接写系统 temp dir（H5）。
