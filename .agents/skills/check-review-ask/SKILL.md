---
name: check-review-ask
description: 在 Standard / Deep 变更、>3 文件改动、Bug 修复、安全/协议/存储/门禁改动、核心规范/多文档重构、单任务完成、返工后二审或合并代码前，派发全新独立只读 research 子代理审查全量非截断生产+测试 Diff 时使用。
---

# Mio 常规代码评审与返工二审

本技能统一收口全仓的**单任务快审、常规改动评审、静默 Bug 深扫与返工二审**，严格执行 [REVIEW.md](../../../REVIEW.md) 宪章（`P0–P3`、`5-Comment = 1-P2`、`Diff-before-Description`、`check-for-relatives`、`principled-change`、`no-stale-docs` 与 ReDoS 防护）。多提交批次、跨端或安全/权限/性能深度评估还必须调用 **`check-anti-faking`**。

## 一、触发时机与评审硬闭环

- **强制必须（零豁免）**：Standard / Deep 级变更、改动 `>3` 文件、任意 Bug 修复、触及安全/沙箱/权限/协议/SQLite/门禁脚本（`tools/*.py`）、改动 `AGENTS.md`/`REVIEW.md`/`global-redlines.md` 或 `>3` 份文档规则技能、返工修复 `P0–P2` 后二审、合并前。
- **反逃逸铁律（严禁作者自审与截断秒判）**：
  1. **强制全新只读 `research` 子代理**：一审（`Code Reviewer`）与返工二审（`Incremental Re-Reviewer`）必须分别派发全新无前序实现/辩解上下文的 `invoke_subagent(TypeName="research")`；**作者在本会话自查绝不构成有效复检**。
  2. **生产 + 测试全量非截断 Diff**：必须传入本次改动的**全部生产文件与全部测试文件**（`git diff $(git merge-base main HEAD)...HEAD` 或未提交工作树显式清单）；**严禁对着 `<truncated ...>` 截断输出下裁决**——遇到截断必须读完落盘完整文件或按模块分片读完，并在报告中逐一列出已审阅文件清单。

1. **控制粒度与锁定全量 diff**：高风险、跨模块或契约/门禁变更逐项独立评审；连续同构机械小任务可按批次合审，避免过度碎片化冷启上下文。
   ```powershell
   $BASE_SHA = git merge-base main HEAD   # 或 git rev-parse HEAD~1
   $HEAD_SHA = git rev-parse HEAD
   # 多轨并行未提交工作区评审：git status -s 核清全部生产+测试文件后显式传入 git diff -- <全量清单>
   ```
2. **派发全新只读评审子代理（`invoke_subagent(TypeName="research")`）**：绝不传入当前会话自我辩解历史。
   - 一审填 [references/code-reviewer-prompt.md](references/code-reviewer-prompt.md)（复杂改动同步启用 [references/quiet-bugs-and-prover.md](references/quiet-bugs-and-prover.md) 的发现/过滤解耦与二次静默 Bug 深扫；Rust 专项深审与重复轮子猎杀按 [references/rust-and-duplication-review.md](references/rust-and-duplication-review.md) 执行）；
   - 返工二审填 [references/re-review-prompt.md](references/re-review-prompt.md)（附上轮问题清单与修复说明）；若作者拟驳回 `P0/P1`，按 [references/quiet-bugs-and-prover.md](references/quiet-bugs-and-prover.md) 启动「二审举证申诉（`2nd-prover appeal on dismissal`）」。
3. **核实与返工纪律（对齐 `REVIEW.md`）**：
   - 收到意见先走 **`check-review-reply`** 逐条对照源码核实（禁盲从与点状补丁）；返工前对同族变体（`check-for-relatives`）跑最小对抗矩阵自测；
   - **`P0`（Critical）**：必须**立刻**修复并重跑独立二审，绝不带着阻断项继续叠代码；
   - **`P1`（High / Important）**：必须在**本阶段收口前**修复并重跑独立二审；
   - **`P2`（Medium，含 5-Comment 自动升格）**：默认须在合入前修复并过二审；**仅当人类用户显式书面同意方可延后**，严禁 Agent 自行签字延后；
   - **`P3`（Minor）**：顺手可修则修，否则留痕；对纯正则/词法静态门禁，脱离真仓可触发路径的极端合成文法边角统一归 `P3/Minor`（已知词法边界），不阻断合并。

<HARD-GATE>
1. **无独立只读复检禁止放行**：凡命中强制触发范围而未完成全新 `research` 子代理审阅全量非截断（生产+测试）Diff 与改后独立二审的，严禁进入 `check-verify` 宣称完成。
2. **2 轮二审熔断铁律**：同一任务连续 **2 轮二审仍未通过**，必须立刻停止自动返工循环，将精确分歧、验证状态与收益权衡上报用户拍板——**严禁**自动滑入第 3、4 轮边际微调死循环。
</HARD-GATE>

## 二、红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “自己扫一眼 diff / 只改了文档和规则不用派评审” | 实现者存在确认偏误，且 `>3` 份文档/核心规范/门禁脚本明文禁止免检，必须派独立 `research` 子代理。 |
| “命令输出被截断了 6KB，前面看起来没问题就判 APPROVED” | 严禁对 `<truncated ...>` 下结论，漏审测试文件或后半段 Diff 正是放过回归的头号元凶。 |
| “Critical/P1 先记着等下个任务修 / P2 我自己决定延后” | `P0/P1` 必须立刻止血，`P2` 仅人类用户可授权延后，Agent 无权自行豁免。 |
| “第 2 轮又挑出极端合成文法怪兽，再修第 3/4 轮凑满分” | 触及 2 轮熔断且属 Scope Creep，应定性 Minor 或上报拍板。 |
| “返工只改点到的 1 个样例 / 把聊天历史粘给评审者” | 必须做同族变体（`check-for-relatives`）自测，且绝不喂自我辩解历史污染评审。 |
