---
name: code-subagent
description: 在 Mio 中执行多任务 plan-tasks 方案，或面对 2 个及以上无共享状态独立任务/跨端轨道需要派发子代理分任务或并行编码时使用。
---

# Mio 子代理分任务与多轨并行编码

本技能负责拆分上下文、派发实现子代理、看门狗防挂死与并发合龙。评审、二审与对抗审计一律交棒 **`check-review-ask`** 与 **`check-anti-faking`**，绝不自建审查模板。

## 一、并行 vs 串行判定

共享契约（`docs/specs/`、公共签名）须已在 `plan-spec`/`plan-tasks` 锁死：
- **同回合并行**（须同时满足）：① 无先后依赖；② 修改文件白名单**完全不重叠**；③ 不争抢同一全仓构建锁（全仓 `cargo`/`gradlew` 由主控合龙后统一跑）。
- **严格串行**：下游消费上游产出或触及同一文件/契约。

## 二、防挂死与并发提交硬门禁

<HARD-GATE>
1. **主控看门狗兜底**：派发任何读写子代理（`TypeName: "self"`）必须同步调用 `schedule` 挂一次性闹钟（单任务 600s、多模块修复 900s，`TimerCondition` 绑定子代理 `conversationId`，完成后自动取消）。闹钟一响立刻读其 `transcript.jsonl` 尾部：若卡死或陷入试错循环，立即 `manage_subagents(kill)` 接管或发纠偏指令，**严禁无限静默干等**。
2. **多轨并行禁子代理直提**：并行派发 2+ 实现子代理（或共享工作区存在并发会话）时，**强制禁止子代理执行 `git commit`**；由主控汇总验收后按依赖顺序逐笔用 `git add -N -- <新文件>; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; git commit --only -m "..." -- <显式清单>` 提交（遵守 `global-redlines.md` #8）。
3. **子代理 90s 无进展强杀 & 3 次失败熔断**：派发模板必须强制遵守 `global-redlines.md` #7（超时且 >90s 无新日志立刻 `manage_task(kill)`）及 `code-debug` 3 次失败即回报 `BLOCKED`。
</HARD-GATE>

## 三、编排流程

1. **建账本与控粒度**：核对分支，用 `update_steps` 建全量清单；高风险/跨模块/契约任务逐项交棒 `check-review-ask`，连续同构机械小任务可按批次合审，避免过度碎片化冷启上下文。
2. **精准派发**：用 `invoke_subagent(TypeName="self", Model="inherit")`（除非用户明确要求其他模型）填 [references/implementer-prompt.md](references/implementer-prompt.md)（传入单任务要求 + 契约片段 + 独占文件白名单 + 对应 `.agents/rules/` 路径 + 验证命令 + 提交策略），同步挂 `schedule` 闹钟；绝不塞无关历史。
3. **响应式等待与续聊**：正常期不轮询；`NEEDS_CONTEXT` 用 `send_message` 续聊原实现者；`BLOCKED` 或看门狗命中则查 transcript 尾部，清僵死进程后切 `code-debug` 或请用户拍板。
4. **单任务验收与全量合龙**：核对子代理未越界、实跑结果无误后按序提交、`update_steps` 标 `done` 并按需交棒 `check-review-ask`（返工用 `send_message` 发回原实现者）；全量合龙时先查 `git diff --stat` 核对文件集合与零冲突，再交棒 **`check-anti-faking`** → **`check-verify`** → **`check-branch`**。

## 四、红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “两个子代理顺手改同一文件 / 各自 `git commit` 省事” | 必然互相覆盖、撞 `.git/index.lock` 或误提交脏文件，必须独占文件且并行时由主控按显式路径提交。 |
| “子代理跑测试慢，不挂看门狗再等等看” | 主线程死锁或僵死 Daemon 不会自愈，不挂看门狗等于无限空等。 |
| “把 20 个同构小改动拆成 20 个子代理各审 3 轮” | 反复冷启与构建爆炸，同构小任务应按批次合审并靠 `check-anti-faking` 兜底。 |
| “顺手在主控扫一眼 diff 就不调 `check-*` 了” | 主控存在确认偏误，独立评审与反掺假必须交棒 `check-*`。 |
