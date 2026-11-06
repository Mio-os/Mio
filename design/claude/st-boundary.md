# MineChat × SillyTavern 接入边界（铁律全文）

> 本文件 = ST 接入边界的**唯一权威详版**（原根 CLAUDE.md §1.1 拆出，2026-09-22）。
> 根 `CLAUDE.md` 只留摘要；任何触碰 ST 四件套 / 宏 / 正则 / 世界书 / 预设 / 角色卡的任务，动手前先读本文件。
> **定位前提（2026-11-01 用户口径纠正）**：ST 四件套是**注入层的参照实现，不是产品核心**——产品核心 = Agent 运行器（`architecture.md` §1）。本文件只约束「注入层怎么接」，不约束产品形态；**借的是可编辑注入 DSL（槽位 / 触发 / 正则 / 宏），不是酒馆的玩法**。角色扮演是产出场景之一，不是目的。

---

## 1. 铁律

**MineChat 对 SillyTavern 的接入范围仅四件：预设、正则脚本、世界书、角色卡（V2）。**

- 其余 ST 功能 / 官方扩展（包括但不限于：ST 的向量存储/RAG 扩展、摘要 summary、作者附言、群聊等）**一律不接、一律不超**。
- 四件套之内也只取**提示词拼装（注入）逻辑**：ST 的生成类型（normal/continue/impersonate/swipe/regenerate/quiet）及其配套的触发器过滤（injection_trigger）、禁止覆盖（forbid_overrides）**永不适配、永不接线**——此二字段仅在模型/存储层保留做预设导入导出往返保真，管线不消费、UI 不露出（条目编辑器「其他」页签已铲除，2026-09-18）。
- MineChat 原生自增能力（如 RAG 检索）走**自有通道**（如显式工具调用），**不模仿** ST 扩展的机制、不隐式注入 prompt 管线、不碰四件套语义。
- **单组装路线（#73 提示词工程统一；SIMPLE/PRESET 双路线与注入模式已退役）**：只有一条预设路线（`PromptBuilder.build`），载荷两层（会话快照绑定 → 内置 `builtin_default` 兜底；再缺失 = 工程事故可读报错）；助手级「系统提示」已整体移除（2026-11-06 用户令）——提示工程载体只剩**角色卡 + 世界书 + 正则**，卡 `system_prompt`（= 助手 `mainPromptOverride`）经 `{{charPrompt}}` 宏站位进 main 条目。
- **新增任何"ST 同款"能力前先对照本节：不在四件套内 → 拒做。**

## 2. 历次裁定（结论即护栏，防复发）

| 裁定 | 结论 |
|---|---|
| 宏引擎归属（2026-09-20） | **= 四件套基础设施**：角色卡/世界书/预设/正则脚本的文本在消费前普遍要过宏解析（{{user}}/{{char}}/strftime 等），`prompt/macro` 属四件套链路必要组成，**不算超范围借鉴、不得铲除**。 |
| 正则脚本「显示变换」通道（2026-09-20） | ST 正则脚本明确支持展示态变换（transform for display），MineChat 对应 feature:chat 的 DisplayRegexTransformer/DisplayMacroEvaluator（气泡显示皮，不回写库、不进 prompt），**属四件套「正则脚本」范围内正当能力**。 |
| ```` ```html ```` 围栏 与 消息内 HTML 组件（2026-10-09） | **围栏代码块 = 源码卡，与 ST 一致**：ST 源码里**没有任何**「去围栏渲染成 HTML」逻辑，ST 自己也是 `pre code` 代码卡（`script.js` 对 `.mes_text pre code` 只加复制按钮）⇒ MineChat 现状**不是缺口**、不得为了「好看」私加去围栏。<br>**消息内 HTML/iframe 交互组件渲染不在四件套范围**：ST 原版做不到（靠酒馆助手类扩展提供）⇒ MineChat 不从 ST 借鉴任何语义。**已另立原生通道**（2026-10-10 立项 → `design/功能/富内容渲染/方案.md`，自建 WebView 快照管线非 ST 语义：```mermaid```/```` ```html ```` 围栏经后台渲染成快照卡；与 `htmlEnabled` 正文白名单两门各管各的——方案坑点 #15）。<br>**显示端解析语义仍以 ST 为最高参照**：`style`/`script` 必须在**字符串阶段**先摘（ST `chats.js:536 encodeStyleTags` → DOMPurify → `:551 decodeStyleTags`），解析器不得有机会把它们的内容吞成正文。<br>**未知标签内的换行 → `<br>` 与首尾 `trim` 亦同参照**（`chats.js:1944` `node.innerHTML.trim()` + `:1959-1971` 逐 `\n` 插 `<br>`）：**块级元素旁的换行属布局空白、不得占行**——否则源里 1 个空行会被放大成 2~3 个（2026-10-09 实修，台账 #33 问题三）。 |
| 消息树 / 开场白播种（2026-09-20） | **不在 ST 借鉴范围**。消息树按 **ChatGPT 式分叉树**规范（孩子挂当前选中版本行、切版本=切整棵下游、编辑=开新分支+保存并提交）；开场白播种为**懒播种**（新聊天态虚拟预览，首次发送才建会话+整组落库——避免每次启动新建空会话）+ **创建瞬间快照**（播种后角色卡/用户档案再改动不回改已建会话）。 |
| 生成类型 / injection_trigger / forbid_overrides | **永不适配、永不接线**（见 §1 第二条）。仅在模型/存储层保留做预设导入导出往返保真；管线不消费、UI 不露出。条目编辑器「其他」页签已铲除（2026-09-18），**不得恢复**。 |
| 按名查找提供商（getByName） | 已铲除，**身份定位一律 id**。 |
| 注入入口 = 注入模式（2026-10-22 改写自 2026-09-23「预设 = 唯一入口」） | **模式 = 唯一入口**（`SIMPLE` 默认、且默认值永固定 / `PRESET`）：`SIMPLE` 零注入且绑定不消费；`PRESET` 载荷按 会话 → 助手 → 内置全局预设 解析，死引用下沉。**绑定永不为空**（助手默认绑定 = 内置预设，被删引用回落助手值）⇒ 无「未绑定」态、门禁降级为工程护栏。**不做默认路线回落**（路线永不从数据推导）。模式**允许露在 UI**（原「不露路线选择器、不加路线提示」随本次改写撤销），但不得扩成第三档。详版 → `design/功能/提示词模式路由/方案.md` |
| 预设 12 模板键裁 + 卡字段宏站位 + 旧引擎删除（2026-11-06，用户拍板 B） | **不再采用 ST 官方预设面**：① 格式模板 ×5 + 实用提示词 ×7 共 12 键**存储层一并裁**（导入即弃、导出不回写——正式放弃该 12 键的往返保真；预设「模板」页签整页删除，squash 保留在配置页）；② 卡字段 marker 条目（charDescription/charPersonality/scenario/personaDescription/dialogueExamples）转**宏站位普通条目**：marker=false、默认内容 = 对应卡字段宏（`DefaultPresetFactory.CARD_FIELD_MACRO` 单一权威源，mapper 导入换算 / 播种形状自愈同源）、条目页**就地可编辑**；③ 宏引擎只留新引擎，旧引擎簇已删。管线对齐：cf 四值回灌宏上下文 ⇒ 卡字段宏站位产物与旧槽位**逐字节一致**（pipeline golden 全链验证）。 |
| 助手系统提示移除 + main/jailbreak 去盒（2026-11-06，用户令） | **盒子只剩三个**：worldInfoBefore/worldInfoAfter/chatHistory——此外不存在任何槽位/覆盖/合并语义。① 助手级「系统提示」字段（`Assistant.systemPrompt`）**全链移除**（model/DB/UI/播种；schema v50 清库）；卡 `system_prompt` 落位 `mainPromptOverride`（卡字段，角色卡面保留），管线 `{{charPrompt}}` 宏唯一取值口；② `main`/`jailbreak` 转宏站位普通条目（默认 `{{charPrompt}}`/`{{charInstruction}}`，与卡字段同款可编辑）；`buildSlots` 收缩到世界书两键，main/jailbreak 覆盖槽退役；③ 流程节点 prompt 经 `mainPromptOverride` 承载（FlowTurnService）。 |

## 3. ST 兼容语义的实现基准

- 四件套行为以 **ST 源码为最高参照**逐字节对拍（`core:domain` prompt/ 六子包：card / macro / regex / worldbook / preset / pipeline）；**B 方案偏差面**（2026-11-06）：预设模板/实用提示词 12 键不建模 + 卡字段条目宏站位——preset/pipeline golden 相关期望已手工修订，**勿用 Python 生成器重刷**。
- 宏引擎 = ST Macros 2.0 纯 Kotlin 移植（无 QuickJS）**唯一引擎**；旧引擎（MacroEvaluator/Strftime/旧单遍扫描簇/LegacyDualRunDiffTest）已删（2026-11-06 用户明令，见 §2 B 方案裁定）。
- 世界书激活扫描 matchKeys = ST 语义：斜杠正则覆盖一切 / 平文本字面量 × 大小写敏感 × 完整单词。
- 正则脚本执行语义权威源 = **ST 前端源码**（engine.js / utils.js 坐标见 `design/功能/正则宏求值/方案.md`）。
- 相关设计档案：`design/功能/ST组装管线/`、`design/功能/新宏引擎接入/`、`design/功能/显示正则通道/`、`design/功能/正则宏求值/`、`design/功能/编辑落库通道/`。
