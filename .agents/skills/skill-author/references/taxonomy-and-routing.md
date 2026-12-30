# Mio 指令归属宪法与路由协议（L0–L5）

本指南回答两个前置问题：**一条新约束/知识到底应该放进哪一层？各层之间如何互相路由而不膨胀上下文？**

## 一、为什么必须严格分层（防 Context Rot）

LLM 上下文窗口是稀缺公共资源。将所有规则、平台坑、工作流和代码模板堆进常驻提示词或胖 `SKILL.md`，必然引发三类退化：
1. **注意力稀释（Lost in the Middle）**：被大量无关文字淹没的关键禁令权重下降，模型在长对话与高压下高频失忆；
2. **规则互相污染与打架**：同一约束散落 3–4 处，修改一处漏三处，形成内部矛盾；
3. **Token 与延迟倍增**：每一轮 Agent 循环都会重发全部常驻上下文，无效文字在多轮工具调用中被成倍放大。

## 二、L0–L5 六级精准判定矩阵（与 `AGENTS.md` 对齐）

| 层级 | 载体 | 放什么（核心特征） | 上下文成本 | 约束性质 | 常见错放反例 |
|---|---|---|---|---|---|
| **L0 物理卡口** | `tools/*.py` · `pre_commit_check.py` · `.agents/hooks.json`（当前仓库未启用，按需新建） | 可由正则/AST/脚本/命令 100% 判定的硬禁令 | **0 Token** | **确定性强制**（模型无法绕过） | 把“禁止裸 `z-20`”“禁止 `docs/superpowers/`”只在文档里写十遍而不写门禁/Hook |
| **L1 根宪法与评审宪章** | `AGENTS.md`（`CLAUDE.md`/`GEMINI.md` 桥接）· `REVIEW.md` | 顶层总纲、40-20-40 闭环、评审量化红线与全局导航 | 每轮常驻（须极简） | 概率约束（高权重） | 把仅限 Android 测试或 Rust 工具链的细节塞进 `AGENTS.md` |
| **L2 系统拓扑与模块地图** | `ARCHITECTURE.md` · `{core,android,desktop,website}/README.md` | 高层架构边界、四端就近源码索引、受控规则块与 `Known Tradeoffs` | 按需查阅 | 结构导航（受 `docGate` 120 行与受控块校验） | 在四端 `README.md` 内塞入多步工作流或大段代码实现 |
| **L3 静态不变量规则** | `.agents/rules/global-redlines.md`（`always_on`）与 6 份领域规则（`glob` / `model_decision`） | 全仓无条件底线及某端/某类文件下静态不变的红线、禁区与平台地雷（What / Never） | 常驻极简；领域规则**未命中 = 0 Token** | 概率约束（命中时高权重） | 把 Android Windows `OkioStorage` 地雷重复抄进 `plan-spec`、`code-tdd`、`code-debug` 三个 Skill |
| **L4 流程与配方技能** | `.agents/skills/<name>/SKILL.md` + `references/*.md` | 多步骤动态流程、状态机、编排熔断、垂直配方与报告模板（How / Workflow） | 元数据 ~100 Token；主干按需加载；`references/` 命中分支才读 | 概率约束（流程引导） | 把 150 行检查清单或代码模板直接内联在 `SKILL.md` 主干而非拆进 `references/` |
| **L5 工程手册与机器契约** | `docs/specs/` · `docs/adr/` · `docs/guides/` · 会话 Artifact | 机器契约 JSON、历史架构决策、7 册人类运维/专题手册、一次性设计/计划/审计报告 | 仅主动查阅时消耗 | 参考真源（`specs/` 受 `contractGate` 强校验） | 把未实装规划写成现行事实，或把设计稿写进仓库 `docs/superpowers/` |

## 三、冲突裁决优先级

当不同层级的指示发生冲突时，严格按以下优先级裁决：
1. **L0 物理卡口**（工具/脚本直接拒绝，不可协商）；
2. **用户当前直接指令 & L1/L3 规则**（静态约束永远压过动态流程）；
3. **L4 技能**（流程必须服从上述所有静态约束）。

## 四、三大路由协议（零复制粘贴铁律）

1. **Skill → Rule 单行路由**：
   - 任何静态边界、API 禁区、平台地雷只写唯一 1 份在 L3 `.agents/rules/*.md`；
   - Skill 主干或子代理派发模板只需 1 行指针（如“操作 Android 测试文件前读取 `.agents/rules/android-testing.md`”），**严禁在 Skill 正文复述规则细节**。
2. **Skill → `references/` 三层渐进披露**：
   - Level 1：仅 `name` + `description`；
   - Level 2：`SKILL.md` 主干保持极瘦（推荐 ≤ 80 行），只放流程步骤、`<HARD-GATE>` 熔断与条件路由；
   - Level 3：长清单、提示词模板、语言级代码配方全部下沉 `references/*.md`，主干写清精确读取条件（“仅当命中 X 场景时读取 `references/Y.md`”）。
3. **Skill → Skill 跨阶段交棒**：
   - 严格遵守 `plan-*`（开发前）/ `code-*`（开发中）/ `check-*`（开发后）三阶段零串门；
   - 跨阶段衔接只写“交棒 `<skill-name>`”，绝不在 `plan-*` 或 `code-*` 内私藏评审或反掺假细则。

## 五、瘦身重构触发线（出现即拆分去重）

- 同一条约束或平台坑在仓库 `.agents/` 中出现 **≥ 2 处全文复述** → 立刻抽回唯一 L3 Rule 或单个 `references/`，其余位置改为单行路由指针；
- 单个 `SKILL.md` 主干超过 **100 行**（硬警戒 120 行）→ 将模板、清单或示例下沉 `references/`；
- `global-redlines.md` 超过 **10 条 / 30 行** → 将非全仓通用条文降级至 L3 领域规则或 L0 门禁；
- `AGENTS.md` 超过 **100 行**、`REVIEW.md` 超过 **140 行**、或四端模块 `README.md` 超过 **120 行** → `docGate` 3.0 直接报错，须外链至 `docs/guides/` 或 `.agents/`。
