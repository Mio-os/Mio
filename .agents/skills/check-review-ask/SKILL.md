---
name: check-review-ask
description: 在单任务实现完成、常规功能改动完成、返工修复后需要二审，或合并代码前需要核验是否符合契约与代码质量标准时使用。
---

# Mio 常规代码评审与返工二审

本技能统一收口全仓的**单任务快审、常规改动评审与返工二审**。若改动涉及多提交批次、跨端（Rust + Desktop + Android）、权限/安全/存储/配置或打包发版前深度评估，还必须执行对抗式深度审计 **`check-anti-faking`**。

## 一、何时触发

- **必须**：`code-subagent` 每个独立任务完成后、常规功能完成准备合并前、修复 Critical/Important 意见后需要二审时；
- **推荐**：复杂 Bug 修完后、重构基线核查或排查卡壳需要全新视角时。

## 二、发起评审流程

1. **锁定精确 diff 范围（Windows PowerShell 5.1）**：
   ```powershell
   $BASE_SHA = git rev-parse HEAD~1   # 或 git merge-base main HEAD
   $HEAD_SHA = git rev-parse HEAD
   ```
2. **派发全新只读评审子代理**：
   - 使用 `invoke_subagent`（`TypeName: "research"`，独立上下文，绝不传入当前会话的自我辩解历史）；
   - 一审填充 [code-reviewer-prompt.md](code-reviewer-prompt.md)，传入 `{DESCRIPTION}`、`{PLAN_OR_SPEC}`、`{BASE_SHA}`、`{HEAD_SHA}`；
   - 返工后二审填充 [re-review-prompt.md](re-review-prompt.md)，额外附上上轮全部问题清单与修复说明。
3. **处理评审结果**：
   - 收到意见后先走 **`check-review-reply`** 逐条对照源码核实（禁止盲从或点状打补丁）；
   - **Critical**：必须立刻修复并重跑二审；
   - **Important**：必须在本阶段收口前修复并重跑二审；
   - **Minor**：顺手可修则修，否则明确记录留痕；
   - 同一任务若连续 **2 轮二审仍未通过**，停止自动循环，将精确分歧与证据上报用户拍板。

## 三、红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “我就自己扫一眼 diff 吧，不用派评审子代理” | 实现者带着刚写完的思维惯性存在盲区，必须派全新只读子代理盲审。 |
| “改动很小，不用走评审” | 小改动正是顺手引入旁路 `if` 或漏更契约的高发区。 |
| “Critical 先记下来，等下个任务再修” | 带着 Critical 继续往后叠代码会让错误级联放大，必须立刻止血。 |
| “把整段聊天历史粘给评审者，方便他理解” | 只给需求/契约与精确 diff，绝不把自我辩解历史喂给评审者污染判断。 |
