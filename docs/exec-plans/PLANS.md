# Mio Execution Plans (`PLANS.md`)

> 源自 OpenAI 官方 `openai-cookbook/articles/codex_exec_plans.md`，面向 Mio 仓库多小时/跨模块复杂改造的**活体设计单规范**。

凡跨 3 个以上模块、涉及架构/契约/门禁重构，或预计超过 1 小时的任务，必须先在 `docs/exec-plans/active/<slug>.md` 建立一份自包含的 ExecPlan，并在收工后归档至 `docs/exec-plans/completed/`。

## 不可妥协的 5 条铁律

1. **完全自包含（Self-Contained）**：把读者当成完全不了解此前聊天记录的新手——仅凭当前代码树 + 本文件，就能从头到尾跑完实现与验证。
2. **活体文档（Living Document）**：每完成一个里程碑或发现意外边界，必须实时更新 `Progress`、`Surprises & Discoveries` 与 `Decision Log`，不允许变成写完即忘的死文档。
3. **可观测结果导向（Outcome-Focused）**：验收标准必须写成机器或人可复现的行为与退出码（例如“执行 `python tools/ast_gate.py` 输出 `0 violations` 且对故意坏样本返非零”），绝不写“已加上某结构”这种内部自嗨句。
4. **全量分母守恒**：凡涉及“全仓扫描 / 全量治理”的 ExecPlan，必须配套一份 `manifest.json`（由脚本枚举全量条目并全部初始化为 `"passes": false`），严禁在执行中途删项、合并项或偷偷缩小分母。
5. **幂等与可恢复**：每一步命令可重复执行、给出明确工作目录与回滚方式，并在最后经过**独立干净上下文裁判**复审。

## 标准 ExecPlan 骨架

```markdown
# ExecPlan: <简明行动标题>

> 本文件按 `docs/exec-plans/PLANS.md` 维护；`Progress`、`Surprises & Discoveries`、`Decision Log`、`Outcomes & Retrospective` 为必填活体段。

## Purpose / Big Picture
（2–4 句说明用户/工程获得什么可观测能力，如何验证它真实工作。）

## Progress
- [ ] (YYYY-MM-DD HH:MM) 里程碑 1 ...

## Surprises & Discoveries
- Observation: ...
  Evidence: ...

## Decision Log
- Decision: ...
  Rationale: ...
  Date: ...

## Context and Orientation
（关键路径、模块依赖与非显然术语定义。）

## Plan of Work & Concrete Steps
（逐文件编辑计划与精确可执行命令。）

## Validation and Acceptance
（必跑门禁、正反例测试与实测预期输出。）

## Idempotence and Recovery
（可重跑性与失败回滚方案。）

## Outcomes & Retrospective
（完工后如实记录交付结果、残留风险与教训。）
```
