# 提示词组装、宏/正则管线与三层上下文漏斗

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust 真核（`mio-prompt` / `mio-kernel`）与客户端展示正则

本篇定义 Mio 的**显式预设提示词单轨管线、宏与展示正则引擎、项目规范/记忆注入预算以及 L1/L2/L3 三层上下文漏斗**；完整限值契约见 [agent-limits.md](../specs/agent-limits.md)。

---

## 1. 提示词单轨装配顺序与 KV-Cache 稳定原则

采用统一显式预设单轨 `PromptBuilder`（零 WorldInfo、零出站正则）：

```mermaid
flowchart LR
    Window["ChainWindow (最新 Summary 至尾部) + ContextView 投影"] --> Slots["默认预设骨架 + 深度注入 (injectionPosition=1)"]
    Slots --> Macro["阶段 6: 宏引擎求值 + 空行折叠 (跳过 chatHistory)"]
    Macro --> Clean["阶段 7–8: 丢弃空行 + 可选 squashSystem"]
    Clean --> Partition["线协议切分: 仅连续前导 system 提顶, 其余转 user <system-reminder>"]
```

### 默认预设骨架顺序
`main` → `personaDescription` → `charDescription` → `charPersonality` → `scenario` → `userProfile`（全局+工作区画像）→ `longTermMemory`（全局+工作区记忆）→ `runtimeContext`（`executionEnvironment` + `project_instructions` + `skill`）→ `dialogueExamples` → `chatHistory`（唯一结构槽，缺失且历史非空时自动兜底追加）→ `jailbreak` → `genUi`（默认关）→ `pluginDev`（默认关）（[preset.rs](../../core-rs/crates/mio-prompt/src/preset.rs)）。

- **宏注入防护（OWASP LLM01）**：阶段 6 仅对受信任系统提示与预设槽位求值，严格跳过不可信 `chatHistory·*` 用户/历史消息内容；`{{roll}}` 骰子硬封顶 `1..100` 颗 × `1..10,000` 面防 CPU/内存 DoS（[macro_engine.rs](../../core-rs/crates/mio-prompt/src/macro_engine.rs)）。
- **KV-Cache 稳定性**：`AgentLoop` 缓存 `prefixRevision` 与 `prefixLen`，回合内默认严格 Append-Only；软着陆禁调工具时保持 `tools[]` 与提示词工具段不变；步间触发压缩/遮蔽后置 `prefixFrozen = true` 防止反复重装前缀。
- **内置 3 套预设**：`builtin_default`、`builtin_zcode`（Code）、`builtin_memory`（整理记忆），内置 `pluginDev` 指南与 Agent Plugins 1.0.0 + QuickJS 对齐（[builtin_presets.rs](../../core-rs/crates/mio-prompt/src/builtin_presets.rs)）。

---

## 2. 宏引擎、展示正则与 ST 资产导入

- **宏引擎**：[macro_engine.rs](../../core-rs/crates/mio-prompt/src/macro_engine.rs) + [macro_vars.rs](../../core-rs/crates/mio-prompt/src/macro_vars.rs) 单遍递归扫描器（`depth <= 16`），支持标准 ST 宏、惰性 `if` / `roll` / `random` / `pick` 与全部 14 个 ST 变量宏及 4 个别名。
- **展示正则（纯展示换肤，绝不篡改模型输入或入库原文）**：
  - 三端共用全局未分组标识 `UNGROUPED_REGEX_GROUP_ID = "__UNGROUPED__"`；
  - 三端正则引擎（Rust [regex_engine.rs](../../core-rs/crates/mio-prompt/src/regex_engine.rs) / Kotlin [RegexReplacement.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/regex/RegexReplacement.kt) / Desktop [displayRegex.ts](../../desktop/src/shared/utils/displayRegex.ts)）均在全局替换循环内**逐段累计校验 `maxOutputChars` 即时熔断**防替换放大 OOM；Rust 另设 `backtrack_limit = 100_000` 与 `delegate_size_limit = 4 MiB` 防 ReDoS；Android `RegexRunBudget` 另配单批 `400ms` / 单脚本 `200ms` 慢脚本隔离。
- **ST 角色卡/预设/正则导入导出**：客户端解析 SillyTavern V1/V2/V3 PNG (`ccv3`/`chara`) 与 JSON 后经标准 REST API 写入 Rust 真核（[CharacterCardJsonParser.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/card/CharacterCardJsonParser.kt) · [StPresetMapper.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/preset/StPresetMapper.kt)）。

---

## 3. 动态三层上下文漏斗

| 层级 / 参数 | 权威默认与触发策略 | 关键不变量与源码落点 |
|---|---|---|
| **上下文窗口** | 未填默认 **`162,000`**；已填按模型真实 `contextTokens` 动态生效（绝不硬截断） | [compression.rs](../../core-rs/crates/mio-prompt/src/compression.rs) |
| **L1 工具输出外置膜** | `> 32,000` 字符 → 内联 `8k` 头 + 落盘指针 + `16k` 尾；磁盘 LRU `32` 份/会话、`32 MiB` 全局 | 覆盖所有工具含 `code_exec` 嵌套调用（[tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs)） |
| **L2 预压缩（批量观察遮蔽）** | 默认窗口 **`50%`**（`compressPrecompactPercent`，可动态调或 `0` 关闭）；`> 2,000` 字旧工具输出折为 `320` 头，保留尾 `8` 条 | 零 LLM 成本；步间带 `16K` 批滞回；遮蔽后从旧锚点扣减 `precompact_freed` 再判 L3（[compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs) · [runner/target.rs](../../core-rs/crates/mio-kernel/src/runner/target.rs)） |
| **L3 触顶硬压缩（LLM 摘要）** | L2 遮蔽后仍超窗口 **`75%`**（`compressTriggerPercent`）触发；保留 `30%`、超时 `120s`、单片 `256` 条、融合提示 | 支持同模型内联 KV 复用摘要 + 按会话连续失败 `3` 次熔断器（[compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs) · [context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs)）；历史旧图滞回逐出（高水位 `10` → 低水位 `4`） |
| **项目规范与常驻记忆预算** | 根目录 `AGENTS.md`/`CLAUDE.md` 与常驻记忆各硬限 **`48 KiB`**（按 UTF-8 字节精准截断） | [runner/target.rs](../../core-rs/crates/mio-kernel/src/runner/target.rs) · [memory_format.rs](../../core-rs/crates/mio-knowledge/src/memory_format.rs) |

---

## 4. 功能文件簇映射表（Feature File-Cluster Map）

| 功能文件簇 | 核心文件落点 | 职责与跨端边界 |
|---|---|---|
| **提示词、宏与预设展开簇** | [builder.rs](../../core-rs/crates/mio-prompt/src/builder.rs) · [preset.rs](../../core-rs/crates/mio-prompt/src/preset.rs) · [builtin_presets.rs](../../core-rs/crates/mio-prompt/src/builtin_presets.rs) · [macro_engine.rs](../../core-rs/crates/mio-prompt/src/macro_engine.rs) · [macro_vars.rs](../../core-rs/crates/mio-prompt/src/macro_vars.rs) · [history.rs](../../core-rs/crates/mio-prompt/src/history.rs) · [server_state.rs](../../core-rs/crates/mio-prompt/src/server_state.rs) | 负责单轨预设拼装、宏安全求值、历史结构化 `Tool`/`Thinking.signature`/`NativeState`/`A2ui` 映射与服务端链式续传判定。 |
| **三层上下文压缩与视图簇** | [compression.rs](../../core-rs/crates/mio-prompt/src/compression.rs) · [compressor.rs](../../core-rs/crates/mio-kernel/src/compressor.rs) · [compressor_helpers.rs](../../core-rs/crates/mio-kernel/src/compressor_helpers.rs) · [context_view_tools.rs](../../core-rs/crates/mio-kernel/src/context_view_tools.rs) · [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs) | 负责 L1 Spill、L2 批量观察遮蔽、L3 分块摘要/融合与按会话压缩互斥/熔断守卫。 |
| **三端展示正则防放大簇** | [regex_engine.rs](../../core-rs/crates/mio-prompt/src/regex_engine.rs) · [RegexEngine.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/regex/RegexEngine.kt) · [RegexReplacement.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/regex/RegexReplacement.kt) · [RegexRunBudget.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/regex/RegexRunBudget.kt) · [displayRegex.ts](../../desktop/src/shared/utils/displayRegex.ts) · [useDisplayRegexScripts.ts](../../desktop/src/features/chat/useDisplayRegexScripts.ts) | 仅作渲染期换肤，三端统一校验语法、防 ReDoS 与循环内 `maxOutputChars` 熔断。 |
