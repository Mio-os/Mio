# 沙箱与零信任安全手册

本手册记录 Mio 的唯一路径安全咽喉、OS 原生沙箱矩阵、三入口权限一致、零信任工作区技能防洗白与工作区防环境劫持边界（源码静态红线见 [rust-core.md](../../.agents/rules/rust-core.md) 与 [untrusted-input-and-security](../../.agents/skills/untrusted-input-and-security/SKILL.md)）。

---

## 1. 唯一路径安全咽喉与敌对路径拦截

1. **禁止局部旁路**：所有文件读写删移、搜索与交付工具（`present`、`patch_git`、`search*`、`workenv_*`、`shell_tools`、`code_exec`、`plugin_host_tools`）全部收口至 `mio-tools` 唯一路径解析与权限网关，严禁在 `SandboxMode::Off` 下自写 `if is_absolute()` 或 `file://` 快捷路径。
2. **敌对路径 Fail-Closed**：统一拒绝 `\0` NUL 字节、`.`/`..` 分段穿越、`dotfile` 隐藏敏感路径、Windows 大小写等价绕过、Windows 尾随 `.`/空格（如 `SKILL.md.`）、Windows NTFS 备用数据流（`:`）与保留设备名。
3. **软链分离与单次读-验（防 TOCTOU）**：
   - 读写校验规范化终极目标位于围栏内并采用单次读-验防竞态切换；
   - 删除/移动必须**不跟随末段软链**（仅解链自身，绝不 `remove_dir_all` 指向目录）；根目录本身为悬空软链时 Fail-Closed；
   - `move` 同时保护 `src` 与 `dst`；删移保护拦截目标自身及其作为工作区/已授权根的**严格祖先目录**，覆盖 Android 挂载别名（`/storage/emulated/0`、`/sdcard`、`/mnt/user/0/primary`、`/data/media/0`）。
4. **跨平台 `EXDEV` 隔离**：跨分区移动回退必须以 `#[cfg(unix)] Some(18)` 与 `#[cfg(windows)] Some(17)` 显式区分，并用独占创建防竞态覆写。

## 2. OS 原生沙箱矩阵（对齐 `contracts.json`）

- **沙箱模式与网络策略**：`sandboxMode` 为 `off` / `strict`；`sandboxNetwork` 为 `inherit` / `deny`；工具审批为 `ALLOW` / `ASK` / `DENY`。
- **六种实装后端（`wireEnums.sandboxBackend`）**：
  - Windows：`windows-appcontainer`（首选强隔离）、`windows-low-il`（低完整性降级）；
  - Linux：`linux-bwrap`（Bubblewrap 命名空间）、`linux-landlock`（内核 Landlock LSM）；
  - macOS：`macos-seatbelt`；
  - Android：`android-proot`（随包 `libproot_exec.so` + `libproot_loader.so`，特权命令另经 `RootCommandGuard` Fail-Closed 门控）。
- **只读沙箱注入变量**：内核向沙箱子进程注入 `MIO_SANDBOX`、`MIO_SANDBOX_ROOT`、`MIO_SANDBOX_CWD`，并**自动剥离 `MIO_SERVER_TOKEN` 等宿主敏感凭据**。

## 3. 零信任技能、三入口权限与防环境劫持

- **三入口权限一致**：主 Runner、`code_exec`、`plugin_host_tools` 共享同一套 `Tool::effective_access(&args)` 逻辑，非法参数 Fail-Closed。
- **工作区技能零信任与反洗白**：
  - 信任接口拒绝空/缺失 `sha256`，核验 `canonicalize(ws.path) == canonicalize(workspace_root)`；
  - 整包指纹遍历严禁跳过同名 `.tmp` 子目录并设总字节上限防 DoS；
  - 封堵借“读 + 删 + 重写/改名/写 `local`”绕过审批的反洗白链路，确保审批提示透明展示真实目标与风险。
- **反宿主环境劫持与安全边界**：
  - 工作区配置/脚本严禁覆写宿主 `HTTP_PROXY`/`HTTPS_PROXY`/`SSL_CERT_FILE`/`PATH`/`PYTHONPATH`/`NODE_OPTIONS`；
  - 敏感文件禁区（`keystore/`、`local.properties`、`android/local.properties`、`website/.env.local`、`.env*`）由 `pre-commit` 与 CI `forbiddenPaths` 双重阻断。
