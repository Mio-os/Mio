# 提示词组装、宏/正则管线与三层上下文漏斗

> **状态**：CANONICAL · **最后核对**：2026-12-16 · **覆盖范围**：Rust / JVM

本篇定义 Mio 的**显式预设提示词管线、宏与展示正则引擎、项目规范/记忆注入预算以及 L1/L2/L3 三层上下文漏斗**；完整限值契约见 [agent-limits.md](../specs/agent-limits.md)。

---

## 1. 提示词单轨装配顺序与 KV-Cache 稳定原则

双核共享统一的显式预设单轨 `PromptBuilder`（零 WorldInfo、零出站正则）：

```mermaid
flowchart LR
    Window["ChainWindow (最新 Summary 至尾部) + ContextView 投影"] --> Slots["默认预设骨架 + 深度注入 (injectionPosition=1)"]
    Slots --> Macro["阶段 6: 宏引擎求值 + 空行折叠"]
    Macro --> Clean["阶段 7–8: 丢弃空行 + 可选 squashSystem"]
    Clean --> Partition["线协议切分: 仅连续前导 system 提顶, 其余转 user <system-reminder>"]
```

### 默认预设骨架顺序（双核字节级对齐）
`main` → `personaDescription` → `charDescription` → `charPersonality` → `scenario` → `userProfile`（全局+工作区画像）→ `longTermMemory`（全局+工作区记忆）→ `runtimeContext`（`executionEnvironment` + `project_instructions` + `skill`）→ `dialogueExamples` → `chatHistory`（唯一结构槽）→ `jailbreak` → `genUi`（默认关）→ `pluginDev`（默认关）（[preset.rs](../../core-rs/crates/mio-prompt/src/preset.rs) · [DefaultPresetFactory.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/preset/DefaultPresetFactory.kt)）。

- **宏注入防护（OWASP LLM01）**：双核在阶段 6 均跳过对不可信 `chatHistory·*` 用户/历史消息内容的宏求值（仅对受信任系统提示与预设槽位求值），同时将 `{{roll}}` 骰子上限双核统一封顶 `1..100` 颗 × `1..10,000` 面防 CPU/内存 DoS（[macro_engine.rs](../../core-rs/crates/mio-prompt/src/macro_engine.rs) · [PromptBuilder.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/pipeline/PromptBuilder.kt) · [DiceRoll.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/macro/engine/DiceRoll.kt)）。
- **KV-Cache 稳定性**：`AgentLoop` 缓存 `prefixRevision` 与 `prefixLen`，回合内默认严格 Append-Only；软着陆禁调工具时双核均保持 `tools[]` 与提示词工具段不变，触发步间压缩/遮蔽后置 `prefixFrozen = true` 防止反复重装前缀。
- **内置 3 套预设**：`builtin_default`、`builtin_zcode`（Code）、`builtin_memory`（整理记忆）；双核 `pluginDev` 指南已统一对齐 Agent Plugins 1.0.0 + QuickJS（[builtin_presets.rs](../../core-rs/crates/mio-prompt/src/builtin_presets.rs) · [PluginDevInstructions.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/preset/PluginDevInstructions.kt)）。

---

## 2. 宏引擎、展示正则与 SillyTavern 资产兼容

| 子系统 | Rust 核现态 | JVM 核现态 | 源码落点 |
|---|---|---|---|
| **宏引擎（Macros）** | 单遍递归字符串扫描器（`depth <= 16`），支持基础 ST 宏、惰性 `if`/`roll`(封顶 100×10000)/`random`/`pick` 与全部 14 个 ST 变量宏及 4 个别名（含数值/JSON 数组/串接语义）；仍缺失变量简写（`.x`/`$x`）、`instruct*`、`datetimeformat` 等 | 完整 SillyTavern Macros 2.0（32 文件，9 态词法器 + CST/AST、15 种变量简写运算、惰性 `if`、`MomentFormat`、`instruct*` 与旧预处理器） | [macro_engine.rs](../../core-rs/crates/mio-prompt/src/macro_engine.rs) · [macro_vars.rs](../../core-rs/crates/mio-prompt/src/macro_vars.rs) · [MacroEngine.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/macro/engine/MacroEngine.kt) |
| **展示正则（纯展示，不改模型输入）** | `fancy-regex` 实现存在但生产链路未接线（无模式缓存、无耗时/慢脚本隔离） | 完整 `DisplayRegexTransformer` + 256 槽 `RegexPatternCache` + `RegexRunBudget`（单批 `400ms` / 单脚本 `200ms` 自动隔离慢脚本，入/出上限 `256 KiB`） | [regex_engine.rs](../../core-rs/crates/mio-prompt/src/regex_engine.rs) · [RegexEngine.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/regex/RegexEngine.kt) · [RegexRunBudget.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/regex/RegexRunBudget.kt) |
| **ST 角色卡/预设/正则导入导出** | 暂无（仅原生 Mio JSON CRUD） | 完整支持 ST V1/V2/V3 PNG (`ccv3`/`chara`) 与 JSON 导入导出 | [CharacterCardJsonParser.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/card/CharacterCardJsonParser.kt) · [StPresetMapper.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/preset/StPresetMapper.kt) |

---

## 3. 三层上下文漏斗与核心预算（双核真实参数对照）

| 层级 / 参数 | 权威规范（[agent-limits.md](../specs/agent-limits.md)） | Rust 核实现 | JVM 核实现 |
|---|---|---|---|
| **默认上下文窗口（不截断真值）** | 未填默认 `162_000`，已填按真实 `contextTokens` 动态生效 | **`162_000`** 缺省 / 实填原样透传（[compression.rs](../../core-rs/crates/mio-prompt/src/compression.rs)） | **`162_000`** 缺省 / 实填原样透传（[ModelInfo.kt](../../core/model/src/main/java/com/mine/mio/core/model/ModelInfo.kt) · [CompressionPlanner.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/task/CompressionPlanner.kt)） |
| **L1 工具输出外置膜** | `> 32,000` 字符 → `8k 头 + 16k 尾` + 落盘 | 对齐（含 `code_exec` 嵌套调用，[tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs)） | 对齐（[ToolOutputSpillHook.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/ToolOutputSpillHook.kt)） |
| **L2 预压缩（默认 `50%`，动态可调）** | 零 LLM 成本批量观察遮蔽（保留尾 8 条） | ✅ **回合前 + 步间批量遮蔽**（`>2,000` 字→320 头、保留尾 8 条，步间带 `16K` 批滞回；回合前遮蔽后从旧锚点扣减真实释放量再判 L3）（[compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs) · [runner/target.rs](../../core-rs/crates/mio-kernel/src/runner/target.rs)） | ✅ **零 LLM 成本批量观察遮蔽优先**（经 `ContextViewStore` 批量折叠旧工具原始输出并扣减预算，仅超 L3 才触发摘要；[ContextBudgetImpl.kt](../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/ContextBudgetImpl.kt)） |
| **L3 触顶硬压缩（默认 `75%`，动态可调）** | 保留 `30%`、超时 `120s`、单片 `256` 条、融合提示 | `75%` / 保留 **`30%`** / `ratio=4` / `120s` / 单片 `256` + 同模型 KV 复用内联摘要（[compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs)） | `75%` / 保留 **`40%`** / `ratio=30` / `120s` / 单片 `256` 4 路并发 + 同模型 KV 复用内联摘要（[ContextCompressor.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/task/ContextCompressor.kt) · [ToolLoopCompactor.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/toolloop/ToolLoopCompactor.kt)） |
| **摘要熔断器（Breaker）** | 连续失败 `3` 次按会话熔断 | ✅ 按会话 `compaction_failures >= 3` 自动熔断（[context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs)） | ✅ `ContextBudgetImpl` 与 `ToolLoopCompactor` 均接入按会话隔离的 `CompactionBreaker`（彻底移除旧全局单例熔断锁） |
| **项目规范与常驻记忆预算** | 各 `48 KiB`（`49,152` 字节） | 根目录首个 `AGENTS.md`/`CLAUDE.md` 限 `48 KiB`；记忆按 UTF-8 字节精准截断（[memory_format.rs](../../core-rs/crates/mio-knowledge/src/memory_format.rs)） | 4 家族 + 多目录 + `@import`（深 4/限 24 篇）限 `64 KiB`（[ProjectInstructions.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/workspace/ProjectInstructions.kt)）；`MemoryPoolBuilder` 已按 UTF-8 字节精准截断（`truncateUtf8Bytes`） |
| **Token 启发式估算** | CJK = `1`，Latin = `⌈n/4⌉`，每消息 `+4` | 图 `+256` / 文档 `+32`（步间遮蔽用 `len/3`） | 图 `+0` / 文本文档 `min(B,256K)/3`（[CompressionBudget.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/task/CompressionBudget.kt)） |
| **历史工具与思考回放** | 保留跨轮连续性 | ✅ 原生回放结构化 `Tool`、`Thinking.signature` 与 `A2ui`（[builder.rs](../../core-rs/crates/mio-prompt/src/builder.rs)） | ✅ 原生回放结构化 `Tool`、`Thinking.signature` 与 `A2ui`（[ChatInputMapper.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/pipeline/ChatInputMapper.kt)） |
