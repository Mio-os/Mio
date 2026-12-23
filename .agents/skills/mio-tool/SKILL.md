---
name: mio-tool
description: >-
  Use whenever adding, modifying, or debugging built-in Agent tools, MCP tool runtime,
  or Agent Plugins 1.0.0 host bridge APIs in core-rs/ (mio-tools, mio-kernel, mio-plugin).
---

# Mio Agent 工具与扩展运行时开发技能

在 `core-rs/` 中新增或修改内置工具、MCP 工具接入或插件桥 API 时，按以下 5 步检查。工具整体模型见 [docs/tools/README.md](../../../docs/tools/README.md) 与 [execution-semantics.md](../../../docs/tools/execution-semantics.md)。

## 1. 声明式元数据单源登记

内置工具统一在 `core-rs/crates/mio-tools/src/descriptors.rs` 的 `TOOL_DESCRIPTORS` 登记（勿在多处散落硬编码表）：
- 明确 `group_id`（对应 25 个工具分组之一）、`exposure_tier`（`Entry` / `Core` / `Deferred`）、外层 `timeout` 档位、`mutates_workspace`（决定是否触发 Shadow-Git 快照与写互斥）以及 `invalidate_scopes`。

## 2. 强类型入参与边界宽容解析

大模型调用工具常出现省略字段、显式传 `null`、给可选数字传 `0` 或编造不存在的字段：
- 入参结构体一律加 `#[serde(deny_unknown_fields)]`，解析失败时返回带合法参数说明的可读报错。
- 所有可选字段统一用 `Option<T>`（兼容显式 `"field": null`）。
- 正整数可选参数（如行数、字数、超时）统一调用 `opt_positive_usize()`（`<= 0` 视同 `None`，**禁止手写 `.clamp(1, N)` 把 `0` 误夹成 `1`**，`hygieneGate[H6]` 会拦截）。
- 字符串枚举参数、URL 协议头与文件扩展名统一走 `mio_model::text_case` 做大小写不敏感解析。
- 涉及嵌套动态 `fields` 对象（如 `config_*`）或出站 URL 时，必须白名单校验键名并走 `mio_llm::validate_outbound_url_*` 防 SSRF。

## 3. 并发模式、取消协作与资源守卫

- **并发模式 (`ToolExecutionMode`)**：默认 `Auto` 会把 `ToolAccess::Read` 工具放入并发批跑。若只读工具会**修改会话上下文/揭示集、等待用户交互、或依赖浏览器/设备页面时序**（如 `context_manage`、`browser_wait`、`browser_screenshot`），必须保持 `ToolAccess::Read` 并显式覆写 `ToolExecutionMode::Exclusive`（不要在调度器里硬编码工具名黑名单）。
- **取消与进程清理**：长耗时循环、等待与外部进程必须监听 `ctx.cancel`；前台子进程取消或被 drop 时通过 RAII 守卫整树终止（Windows `taskkill /T /F`，Unix 进程组），不留孤儿进程。
- **子进程诊断与输出限值**：外部子进程（Shell、CDP、MCP Stdio、PRoot、Hook）严禁 `.stderr(Stdio::null())`（`hygieneGate[H3]` 检查），失败或超时时把尾部 `stderr` 附入报错；大文本输出交由内核 L1 32K 外置膜统一截断落盘（见 [agent-limits.md](../../../docs/specs/agent-limits.md)），不在单工具里私设过小截断；纯过程截图只走 `with_model_images` 回传视觉模型，不挂 `deliverable` 文件卡。

## 4. 必补测试

- 为新增/修改的工具补齐**脏入参四件套**测试：① 省略可选字段、② 可选字段传 `null`、③ 传 `0` 或空串 `""`、④ 传入未知幻觉字段（必须报错拒收）。
- 涉及取消、并发或状态转移时，补齐真实边界单测（`cd core-rs; cargo test -p mio-tools -p mio-kernel`）。

## 5. 文档同步

- 同提交更新 `docs/tools/`（或插件/MCP 对应的 `docs/plugins/`）文档中的工具列表、参数与行为说明，并运行 `python tools/check_docs_and_contracts.py`。
