---
name: check-review-ask
description: 在单任务实现完成、常规功能改动完成、返工修复后需要二审，或合并代码前需要核验是否符合契约与代码质量标准时使用。
---

# Mio 常规代码评审与返工二审

本技能统一收口全仓的**单任务快审、常规改动评审与返工二审**。多提交批次、跨端或安全/权限/性能深度评估还必须调用 **`check-anti-faking`**。

## 一、发起评审流程

1. **控制粒度与锁定 diff**：高风险、跨模块或契约/门禁变更逐项独立评审；连续同构机械小任务可按批次合审，避免过度碎片化冷启上下文。
   ```powershell
   $BASE_SHA = git rev-parse HEAD~1   # 或 git merge-base main HEAD
   $HEAD_SHA = git rev-parse HEAD
   ```
2. **派发全新只读评审子代理（`invoke_subagent(TypeName="research")`）**：绝不传入当前会话自我辩解历史。
   - 一审填 [references/code-reviewer-prompt.md](references/code-reviewer-prompt.md)；
   - 返工二审填 [references/re-review-prompt.md](references/re-review-prompt.md)（附上轮问题清单与修复说明）。
3. **核实与返工纪律**：
   - 收到意见先走 **`check-review-reply`** 逐条对照源码核实（禁盲从与点状补丁）；返工前对同族变体跑最小对抗矩阵自测；
   - **Critical / Important**：必须修复并重跑二审；
   - **Minor**：顺手可修则修，否则留痕；对纯正则/词法静态门禁，脱离真仓可触发路径的极端合成文法边角统一归 `Minor`（已知词法边界），不阻断合并。

<HARD-GATE>
**2 轮二审熔断铁律**：同一任务连续 **2 轮二审仍未通过**，必须立刻停止自动返工循环，将精确分歧、验证状态与收益权衡上报用户拍板——**严禁**自动滑入第 3、4 轮边际微调死循环。
</HARD-GATE>

## 二、红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “自己扫一眼 diff / 改动很小不用派评审” | 实现者存在确认偏误，小改动正是旁路与漏契约高发区。 |
| “Critical 先记着等下个任务修” | 带着 Critical 叠代码会级联放大错误，必须立刻止血。 |
| “第 2 轮又挑出极端合成文法怪兽，再修第 3/4 轮凑满分” | 触及 2 轮熔断且属 Scope Creep，应定性 Minor 或上报拍板。 |
| “返工只改点到的 1 个样例 / 把聊天历史粘给评审者” | 必须做同族变体自测，且绝不喂自我辩解历史污染评审。 |
