# ADR-0003: 工作区与工作环境解耦及全平台 OS 级严格沙箱

- **状态**：Accepted
- **日期**：2026-12-15

## 背景
早期将项目目录与 Linux 容器混为单一概念，导致会话切项目会串容器、无容器平台体验割裂，且软环境变量过滤无法阻止越界读写或未授权联网。

## 决策
1. **工作区（`Workspace`）与工作环境（`WorkEnv`）严格分离**：
   - `Workspace` 代表真实宿主机项目目录，负责会话工作目录与工作区记忆，始终拥有最高目录优先级；
   - `WorkEnv` 代表独立的容器工具链（Android 上每环境独立 `envs/<id>/rootfs/` PRoot 容器），会话绑定它仅提供工具链与容器执行轨，绝不覆盖 `Workspace` 目录。
2. **全平台统一 OS 级严格沙箱（Fail-Closed）**：
   - 协议层统一定义 `sandboxMode`（`off` / `strict`）与 `sandboxNetwork`（`inherit` / `deny`）；
   - 开启 `strict` 时，文件工具硬锁 `sandbox_root`，`workenv_shell` 强制经平台 `SandboxExecutor` 插头执行（Windows AppContainer、Linux Landlock LSM / Bubblewrap、macOS Seatbelt、Android PRoot 剥离 `/sdcard`），底座不可用时 Fail-Closed 拒绝执行，绝不静默降级原生裸 Shell。
3. **废弃旧 `nativeShell` / `extGlobal` 历史开关**：不再用工作环境扩展开关拦截宿主机原生 Shell，权限统一收口至会话权限档位与 `sandboxMode`。

## 后果与强约束
- 容器节点点开工作环境「文件」页签时，严格只展示该容器内部 `rootfs/`，未安装容器返回空态；宿主机目录浏览独立走 `/api/v1/workenvs/fs/*`。
- 多子代理并行编辑同一 Git 仓库支持 `isolation = "worktree"` 隔离与 Shadow-Git 变更快照回滚（默认关闭，需显式开启）。
