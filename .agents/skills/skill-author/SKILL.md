---
name: skill-author
description: 在 Mio 中新增、修改、重构或精简任何规则（.agents/rules/、AGENTS.md、CLAUDE.md）、技能（.agents/skills/）、生命周期钩子（.agents/hooks.json，当前仓库未启用，按需新建）、静态门禁或工程文档（docs/、Artifact）之前使用。
---

# Mio 指令、规则、技能与文档写作总路由

**核心原则：先定层，再按路由读对应子指南，最后动笔。上下文注意力是稀缺公共资源——能用脚本拦死的绝不写文字，能单源放 Rules 的绝不复述进多个 Skill，长细则绝不塞进主干。**

<HARD-GATE>
动笔前必须先完成下方「五级定层决策」，并**只读取命中层级的对应子指南**；严禁不经分流直接把硬性约束或平台地雷塞进 `SKILL.md`，严禁把同一条约束跨文件复述两遍。
</HARD-GATE>

## 一、五级定层决策树（动笔前必判）

```mermaid
flowchart TD
  S["新增或修改任意指令 / 规则 / 技能 / 文档"] --> Q0{"能用脚本 / 正则 / Hook<br/>100% 确定性拦截？"}
  Q0 -->|是| L0["L0 物理卡口（0 Token）<br/>tools/*_gate.py · pre_commit · .agents/hooks.json（未启用，按需新建）"]
  Q0 -->|否| Q1{"静态不变的红线 / 禁区 / 平台地雷？<br/>（What / Never）"}
  Q1 -->|全仓无条件成立| L1["L1 常驻全局规则（极简）<br/>.agents/rules/global-redlines.md · AGENTS.md"]
  Q1 -->|仅特定端 / 文件类型| L2["L2 作用域按需规则（单源）<br/>.agents/rules/&lt;domain&gt;.md（glob / model_decision）"]
  Q1 -->|否| Q2{"多步骤动态流程 / 编排 / 评审 / 排障？<br/>（How / Workflow）"}
  Q2 -->|是| L3["L3 流程技能（渐进披露）<br/>.agents/skills/&lt;name&gt;/SKILL.md + references/"]
  Q2 -->|否| L4["L4 工程文档与契约<br/>docs/{specs,adr,guides} 或会话 Artifact"]
```

## 二、二级子指南路由表（按命中目标懒加载）

| 你的当前任务 | 必读子指南（按需只读对应项） |
|---|---|
| 拿不准该放哪一层、要给现有臃肿规则/技能瘦身去重 | [references/taxonomy-and-routing.md](references/taxonomy-and-routing.md) |
| 新增或升级 L0 物理卡口（`tools/*_gate.py`、`pre_commit_check.py`，或按需新建 `.agents/hooks.json`——当前仓库未启用） | [references/write-hook-or-gate.md](references/write-hook-or-gate.md) |
| 新增或修改 L1 / L2 规则（`AGENTS.md`、`CLAUDE.md`、`.agents/rules/*.md`） | [references/write-rule.md](references/write-rule.md) |
| 新增、重构或精简 L3 流程技能（`.agents/skills/<name>/SKILL.md` 及 `references/`） | [references/write-skill.md](references/write-skill.md) |
| 新增或修改 L4 工程文档（`docs/specs`、`docs/adr`、`docs/guides`、会话 Artifact） | [references/write-doc.md](references/write-doc.md) |
| 对纪律/门禁类技能或规则做 RED→GREEN→REFACTOR 压力验证 | [references/pressure-testing.md](references/pressure-testing.md) |

## 三、全层级统一底线与上线验收

1. **单源路由，零复制粘贴**：静态约束只在 L1/L2 写唯一 1 份；Skill 中一律用 1 行路径指针路由到对应 Rule 或 `references/`，不复述细则。
2. **联动索引同步**：新增或更名技能时，必须同步更新 [skill-router](../skill-router/SKILL.md)（及根 `AGENTS.md`/`CLAUDE.md` 若涉及总控入口）；新增 ADR 必须在 `docs/adr/README.md` 索引。
3. **强制机器验证**：改动完成后必跑以下两项（退出码均为 `0`），纪律/门禁类还须按 [references/pressure-testing.md](references/pressure-testing.md) 完成高压对比验证：
   ```powershell
   python tools/check_docs_and_contracts.py --docs; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; python tools/test_doc_gate.py
   ```
