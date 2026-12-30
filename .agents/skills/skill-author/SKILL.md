---
name: skill-author
description: 在 Mio 中新增、修改、重构或精简任何规则（.agents/rules/、AGENTS.md、CLAUDE.md）、技能（.agents/skills/）、生命周期钩子（.agents/hooks.json，当前仓库未启用，按需新建）、静态门禁或工程文档（docs/、Artifact）之前使用。
---

# Mio 指令、规则、技能与文档写作总路由

**核心原则：先定层，再按路由读对应子指南，最后动笔。上下文注意力是稀缺公共资源——能用脚本拦死的绝不写文字，能单源放 Rules 的绝不复述进多个 Skill，长细则绝不塞进主干。**

<HARD-GATE>
动笔前必须先完成下方「六级（L0–L5）定层决策」，并**只读取命中层级的对应子指南**；严禁不经分流直接把硬性约束或平台地雷塞进 `SKILL.md`，严禁把同一条约束跨文件复述两遍。
</HARD-GATE>

## 一、六级定层决策树（L0–L5，与 `AGENTS.md` 对齐）

```mermaid
flowchart TD
  S["新增或修改任意指令 / 规则 / 技能 / 文档"] --> Q0{"能用脚本 / 正则 / Hook<br/>100% 确定性拦截？"}
  Q0 -->|是| L0["L0 物理卡口（0 Token）<br/>tools/*.py · pre_commit · .agents/hooks.json（未启用，按需新建）"]
  Q0 -->|否| Q1{"根宪法 / 四端模块地图 / 静态不变红线？<br/>（What / Never）"}
  Q1 -->|根总纲与评审宪章| L1["L1 根宪法（极简）<br/>AGENTS.md · REVIEW.md（CLAUDE/GEMINI 桥接）"]
  Q1 -->|架构拓扑与四端就近地图| L2["L2 系统拓扑与模块地图<br/>ARCHITECTURE.md · {core,android,desktop,website}/README.md"]
  Q1 -->|全仓/按域静态红线| L3["L3 静态不变量规则（单源）<br/>.agents/rules/global-redlines.md 与 6 份领域规则"]
  Q1 -->|否| Q2{"多步骤动态流程 / 编排 / 评审 / 排障？<br/>（How / Workflow）"}
  Q2 -->|是| L4["L4 流程与配方技能（渐进披露）<br/>.agents/skills/&lt;name&gt;/SKILL.md + references/"]
  Q2 -->|否| L5["L5 工程手册与机器契约<br/>docs/{specs,adr,guides} 或会话 Artifact"]
```

## 二、二级子指南路由表（按命中目标懒加载）

| 你的当前任务 | 必读子指南（按需只读对应项） |
|---|---|
| 拿不准该放哪一层、要给现有臃肿规则/技能瘦身去重 | [references/taxonomy-and-routing.md](references/taxonomy-and-routing.md) |
| 新增或升级 L0 物理卡口（`tools/*.py`、`pre_commit_check.py`，或按需新建 `.agents/hooks.json`——当前仓库未启用） | [references/write-hook-or-gate.md](references/write-hook-or-gate.md) |
| 新增或修改 L1 / L3 规则（`AGENTS.md`、`REVIEW.md`、`.agents/rules/*.md`） | [references/write-rule.md](references/write-rule.md) |
| 新增、重构或精简 L4 流程技能（`.agents/skills/<name>/SKILL.md` 及 `references/`） | [references/write-skill.md](references/write-skill.md) |
| 新增或修改 L2 / L5 工程文档（`ARCHITECTURE.md`、模块 `README.md`、`docs/{specs,adr,guides}`、会话 Artifact） | [references/write-doc.md](references/write-doc.md) |
| 对纪律/门禁类技能或规则做 RED→GREEN→REFACTOR 压力验证 | [references/pressure-testing.md](references/pressure-testing.md) |
| 现场复盘规则冲突/误判、提示词除垢、Harness 17 病态审计或技能双盲 A/B 评测（精简总览） | [references/prompt-and-harness-audit.md](references/prompt-and-harness-audit.md) |
| 开展 Agent Harness 深度审计（Step 0–7、零信任路径/Git 取证、H1–H4 含全量 17 项跨代病态与 7 项保留清单） | [references/harness-audit-full.md](references/harness-audit-full.md) |
| 编写/迭代技能全解剖、20-Query 触发调优闭环，以及 `grader` / `comparator` / `analyzer` 三角色双盲评测协议 | [references/skill-creator-and-blind-eval.md](references/skill-creator-and-blind-eval.md) |

## 三、全层级统一底线与上线验收

1. **单源路由，零复制粘贴**：静态约束只在 L1/L3 写唯一 1 份；Skill 中一律用 1 行路径指针路由到对应 Rule 或 `references/`，不复述细则（`references/*.md` 超过 `100` 行时在顶部加目录 TOC；模板素材放同目录 `assets/`）。
2. **联动索引同步**：新增或更名技能时，必须同步更新 [skill-router](../skill-router/SKILL.md) 与根 [AGENTS.md](../../../AGENTS.md)（`CLAUDE.md`/`GEMINI.md` 桥接至 `AGENTS.md`）；新增 ADR 必须在 `docs/adr/README.md` 索引。
3. **强制机器验证与独立复检**：改动 `AGENTS.md`、`REVIEW.md`、`global-redlines.md`、`tools/*.py` 门禁脚本或 `>3` 份文档/规则/技能时，**严禁纯文档免检**——必走 **`check-review-ask`** 独立只读复检，并跑通以下两项（退出码均为 `0`），纪律/门禁类还须按 [references/pressure-testing.md](references/pressure-testing.md) 完成高压对比验证：
   ```powershell
   python tools/check_docs_and_contracts.py --docs; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; python tools/test_doc_gate.py
   ```
