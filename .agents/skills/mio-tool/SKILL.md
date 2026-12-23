---
name: mio-tool
description: >-
  Use whenever adding, modifying, or debugging built-in Agent tools, MCP tool runtime,
  or Agent Plugins 1.0.0 host bridge APIs in core-rs/ (mio-tools, mio-kernel, mio-plugin).
---

# Mio Agent 工具与扩展能力开发规范

在 `core-rs/` 中新增或修改内置工具、平台能力适配、MCP 运行时或插件桥接 API 时，按以下五步执行。工具架构见 [docs/tools/README.md](../../../docs/tools/README.md) 与 [execution-semantics.md](../../../docs/tools/execution-semantics.md)。

## 1. 接口解耦与声明式注册

- **核心与平台实现分离**：`core-rs/crates/*` 仅定义平台无关的工具逻辑与 `PlatformAdapters` Trait 接口；依赖特定操作系统的能力（如 Win32 UIA、CDP、Android JNI、OS 沙箱）统一在 `core-rs/platforms/<os>/` 中实现并经启动期注入，不在公共 Crate 中编写平台条件分支。
- **能力与授权分离**：工具实现应完整暴露目标子系统的真实能力，不人为缩水功能范围；访问许可统一交由 `mio-tools/src/policy.rs` 的权限策略（`PLAN` / `GUARDED` / `FULL`）与审批流裁决。
- **单源元数据登记**：内置工具统一在 `core-rs/crates/mio-tools/src/descriptors.rs` 的 `TOOL_DESCRIPTORS` 声明 `group_id`、`exposure_tier`（`Entry` / `Core` / `Deferred`）、`timeout`、`mutates_workspace` 与 `invalidate_scopes`。

## 2. 严格入参反序列化与边界归一化

- 参数结构体必须标注 `#[serde(deny_unknown_fields)]`，反序列化失败时返回包含合法字段说明的明确错误信息。
- 可选字段统一声明为 `Option<T>`，兼容模型显式传入的 `null`。
- 正整数可选参数（行数、字符上限、超时等）统一使用 `opt_positive_usize()`（`<= 0` 归一化为 `None`，禁止使用 `.clamp(1, N)` 将 `0` 误转为 `1`）。
- 字符串枚举、URL 协议前缀与文件扩展名统一使用 `mio_model::text_case` 做大小写不敏感匹配。
- 动态键值对象（如 `config_*` 的 `fields`）须按目标配置域执行字段白名单与 URL/正则合法性校验；外部网络请求统一调用 `mio_llm::validate_outbound_url_*` 防护 SSRF。

## 3. 并发调度、取消清理与输出规范

- **显式并发语义 (`ToolExecutionMode`)**：`ToolAccess::Read` 默认允许批内并发。凡涉及修改会话上下文视图/工具揭示集、等待用户交互或依赖浏览器/设备页面状态时序的只读工具，必须保持 `ToolAccess::Read` 并显式覆写 `ToolExecutionMode::Exclusive`。
- **协作取消与进程回收**：阻塞等待与子进程调用必须监听 `ctx.cancel`；前台子进程在取消或提前释放时通过 RAII 守卫整树终止（Windows `taskkill /T /F`，Unix 进程组信号）。
- **标准错误捕获与输出外置**：外部子进程禁止丢弃 `stderr`（`hygieneGate[H3]` 校验），非零退出或超时时附带尾部 `stderr` 诊断信息；大体积文本统一交由内核 L1 `32,000` 字符外置机制处理（见 [agent-limits.md](../../../docs/specs/agent-limits.md)）；过程截图仅通过 `with_model_images` 注入视觉模型上下文，不生成 `deliverable` 附件卡片。

## 4. 契约与边界测试

- 覆盖四类异常入参用例：① 省略可选字段、② 可选字段传 `null`、③ 传入 `0` 或空字符串 `""`、④ 传入未定义字段。
- 涉及进程管理、取消或跨平台桥接时，补充真实边界集成测试（`cd core-rs; cargo test -p mio-tools -p mio-kernel`）。

## 5. 文档同步

- 同提交更新 `docs/tools/` 或 `docs/plugins/` 中对应的工具参数与行为说明，并运行 `python tools/check_docs_and_contracts.py` 校验通过。
