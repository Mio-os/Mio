---
name: tool-and-bridge
description: 在 core/crates/mio-tools 或 mio-plugin 新增或修改内置 Agent 工具、接入 MCP 外部工具服务、配置 descriptors.rs 元数据（十态生命周期、ToolOccupancy、ToolResourceLock）、对齐三入口 effective_access 权限，或打通 PlatformAdapters 宿主机桥接（core/platforms/*、mio-ffi 与 android/platform/* 9 域 JNI / Desktop 宿主）时使用。
---

# Mio 工具元数据、三入口权限对齐、MCP 与 9 域宿主桥配方

**核心原则：一切工具能力通过统一元数据描述符注册、经唯一路径/权限咽喉裁决、靠 `PlatformAdapters` 注入宿主机实现，零 OS 业务特判渗入 `core/crates/*`。**

动手前必读 [rust-core.md](../../rules/rust-core.md) 与 [docs/guides/sandbox-and-security.md](../../../docs/guides/sandbox-and-security.md) / [docs/guides/plugins-hooks-and-skills.md](../../../docs/guides/plugins-hooks-and-skills.md)。

## 一、内置工具注册与三入口权限对齐

1. **完整元数据（`descriptors.rs`）**：为每个工具精确声明 `ToolCallStatus` 十态流转、并发占用策略（`ToolOccupancy`）与资源锁（`ToolResourceLock`），确保长耗时/写文件工具不会并发互相践踏。
2. **`Tool::effective_access(&args)` 三入口 100% 一致**：
   - 主 Runner、`code_exec` 与 `plugin_host_tools` 必须复用同一份 `effective_access` 判定逻辑；
   - 非法参数、缺失路径或未识别模式一律 **Fail-Closed**，禁止宽容降级为只读；
   - 会话 `localTools` 白名单不可被技能 `owner_group` 或 `ToolRevealRegistry` 绕过；`ToolBefore` Hook 改参为非 `Object` 时安全阻断。
3. **唯一路径与隔离解释器**：所有文件/搜索/交付/Shell 工具必须过唯一路径网关；调用内嵌/托管 Python 工具时使用隔离模式（`trusted_python -I`，屏蔽用户 `PYTHONPATH`/站点包与当前目录劫持）。

## 二、MCP 外部工具与大输出保护

1. **双下划线命名与防劫持**：MCP 工具统一按 `<server>__<tool>` 双下划线命名空间隔离；强校验 URI 归属与保留前缀冲突，禁止外部 MCP 服务冒充内置核心工具。
2. **每次请求新建无状态 MCP 实例与连接安全**：处理无状态外部/代理 MCP 请求时为**每次请求新建无状态 MCP 实例（per-request stateless instance）**，防止跨会话凭证或状态串线。
3. **超长输出二分分页与溢出（Spill）**：单次工具或 MCP 输出超过阈值（`> 25K` 字符或 `agentLimits.spillThresholdChars`）时自动落盘并向模型返回可控头尾摘要 + 偏移分页指引，防止单次工具结果冲爆上下文窗口。
4. **完整工程实践与黑盒评估手册**：MCP 服务命名、双模响应、分页、安全/注解/错误处理最佳实践，以及 10 题零源码静态多跳黑盒评估编制 13 条军规与运行全流程见 [references/mcp-design-and-eval.md](references/mcp-design-and-eval.md)。

## 三、9 域宿主机桥接（`PlatformAdapters`）

- **Rust 侧**：`core/crates/*` 仅依赖 `PlatformAdapters` trait；宿主机原生实现落于 `core/platforms/{android,desktop,windows}/`，Android 经 `core/crates/mio-ffi` 暴露 C/JNI 边界。
- **Android 侧**：9 域原生插头位于 `android/platform/{rustcore,browser,mobile,workenv,tools}`（服从 3 层无环 DAG 且禁依 `:client:*`）；同步阻塞 JNI 调回 Rust 时外层必包 `tokio::task::spawn_blocking`；特权命令必经 `RootCommandGuard`（Fail-Closed）且捕获异常返回安全错误不击穿 ART。
- **原生重编判定**：改动 `core/` 且需真机联调/打包时，先重编 16KB 对齐 `libmio_ffi.so`（`core/scripts/build-android-so.ps1`）或桌面便携包（`desktop/scripts/build-portable.ps1`）。
