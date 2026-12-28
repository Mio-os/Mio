---
name: check-branch
description: 当实现与 check-verify 全量验证均已通过，需要决定如何提交、合并、推送或清理当前开发分支时使用。
---

# Mio 分支收尾与集成交付

**核心原则：先验全绿 → 核对分支与敏感路径 → 让用户拍板集成方式 → 合并后复验再清理。**

## 一、前置核查与用户拍板流程

1. **前置验证与终态兑现门**：
   - 确认 **`check-verify`** 已在当前最终代码树全绿通过（未通过立刻停下修复，严禁进入收尾）；
   - 跨端、多提交、重构、安全或性能批次还须确认 **`check-anti-faking`** Step 1 终态目标全量兑现裁决为 `GOAL_FULFILLED`（参见 [goal-fulfillment-audit.md](../check-anti-faking/references/goal-fulfillment-audit.md)）；若存在未兑现项、部分兑现项或基线/豁免欠债，**必须先向用户亮明底牌并获显式降级/分期签字**，严禁以“已完成”口径发起合并。
2. **工作区与敏感路径检查（Windows PowerShell 5.1）**：
   ```powershell
   git branch --show-current; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; git status -s
   ```
   核对未暂存/未提交任何 `global-redlines.md` #5 所列敏感路径；若有未预期脏文件先向用户说明确认，并核清目标基线分支（通常为 `main`；**若有歧义先向用户确认，绝不猜基线**）。
3. **向用户呈现精确 3 选项并等待拍板**（绝不擅自合并、推送或丢弃）：
   1. **本地合并回 `<base-branch>`**（合并后复跑关键验证，通过后清理特性分支）；
   2. **推送到远端并创建 Pull Request**（保留分支方便响应评审）；
   3. **保持当前分支不动**（仅汇报当前分支名与最新 SHA）。
   *(仅当用户主动明确要求丢弃工作时，才先列出将被永久删除的分支与提交列表，要求用户输入精确词 `discard` 二次确认后再执行。)*
4. **执行用户选定动作**：按 [references/branch-actions.md](references/branch-actions.md) 对应分支命令执行（严守 `global-redlines.md` #8：严禁 `--no-verify` 或未授权 `--force`）。

## 二、红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “用户肯定想合并，顺手合回 `main` / 推不上去加 `--force`” | 集成与强推必须由用户明确拍板授权，绝不擅自操作。 |
| “合并前测过全绿，合并完不用再测了” | 合并可能引入冲突或跨提交交互问题，合并结果必须复跑验证。 |
| “门禁和单测都退出码 0 了，直接进入合并” | 退出码 `0` 可能建立在基线豁免或漏扫目录之上，未过 `check-anti-faking` 终态目标兑现核销严禁合并。 |
| “本地钩子报错太烦，加 `--no-verify` 绕过去” | 钩子正在拦敏感文件或门禁违规，必须修根因，绝不绕过。 |
