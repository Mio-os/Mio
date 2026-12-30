---
name: code-execute
description: 在当前会话中亲自作为实现者，按已批准的 plan-tasks 实施方案逐步编码执行时使用。
---

# Mio 单会话按计划编码

本技能只负责在当前会话按已批准 `plan-tasks` 方案逐步编码与提交；评审、反掺假与分支收尾一律交棒阶段三 `check-*`。

## 一、开工前准备

1. **核对分支与规则**：查 `git branch --show-current` 与 `git status -s`（未经批准不在 `main` 直接做大型实验）；通读计划/设计/契约 Artifact 与涉及端 `.agents/rules/`。
2. **建立账本**：用 `update_steps` 列全所有 Task（防上下文压缩后丢进度或重复实现）。

## 二、逐任务执行循环

对每个 Task 严格执行：
1. **推进状态**：`update_steps` 标当前 Task 为 `in_progress` 并更新 `update_focus`。
2. **真入口先红后绿**：调用 **`code-tdd`** 先红后绿落地该 Task 绑定的前置测试题。
3. **守死契约、范围四分类与单源红线**：严格按 `plan-spec` 签名与 `.agents/rules/` 编码；遇计划外问题必须区分 `必要改动 / 辅助改动 / 顺手发现（登记不扩界）/ 范围膨胀（停下上报）`，严禁中途偷加旁路 `if` 或悄悄把未做完存量塞进 Ratchet；大批量语义等价替换优先用确定性脚本批处理再核查 Diff；DTO/SQLite 变更同步更新 `docs/specs/`。
4. **遇错不盲猜**：任何失败或挂起立刻切入 **`code-debug`**（严格遵守 `global-redlines.md` #7 防挂死与 3 次失败熔断）。
5. **验收、原子提交与销账**：跑通本任务测试（Android 每个测试任务后必单独附 `--rerun`；5 大门禁无增量缓存默认全量执行）与对应门禁；按 `global-redlines.md` #8 显式路径小步提交（含新文件先 `git add -N -- <新文件>; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; git commit --only -m "..." -- <显式清单>`），并用 `update_steps` 将该 Task 标 `done`；关键/高风险任务可先交棒 **`check-review-ask`** 再推进下一项。

## 三、停止并上报用户的条件

遇计划与源码实质冲突、波次检查点发现目标文件非预期外部突发变更（立即 `STOP IMMEDIATELY`）、连续 3 次排障失败熔断、或需破坏性/超范围重构时，立刻停止编码并附证据请用户拍板。

## 四、全部 Task 完成后的交棒顺序

1. **独立只读复检闭环（Standard / Deep 严禁跳过）**：
   - Standard（含 `>3` 文件、任意 Bug 修复、或改 `AGENTS.md`/`REVIEW.md`/`global-redlines.md`/`tools/*.py` 门禁脚本/`>3` 份文档规则技能）→ 必须调用 **`check-review-ask`** 派发全新只读 `research` 子代理评审（改后独立二审）；
   - Deep（跨 `>=2` 端/多提交/安全/沙箱/协议/迁移/性能大批次）→ **`check-review-ask`** + 独立 **`check-anti-faking`** 全分母核销；
2. **`check-verify`**（校验复检闭环与 4 字段账单，无缓存全量实跑取证）；
3. **`check-branch`**（分支收尾）。
