---
name: check-anti-faking
description: 面向 Mio（Rust 核心、Desktop/Tauri、Android/Compose 与契约代码生成）的对抗式跨文件运行时真相、安全越权与测试真伪深度审计。在宣称多提交特性/安全/性能批次完成前、打包发版前，或被要求“深度评估 / 检查有没有掺假 / 查漏洞越权”时使用。
---

# Mio 对抗式深度安全与反掺假审计

**核心原则：测试与门禁全绿只能证明已有断言没挂，绝不能证明用户原始目标已全量兑现、功能在真实运行时真的成立、没有越权漏洞、或测试没有掺假。**

本技能承担三阶段测试体系的**阶段三（终态目标全量兑现核销 + 测试真伪反查与对抗复检）**，通过脱离 diff 的终态盲验、跨文件动态链路推演与无缓存复验揪出范围缩水、空操作代码、运行时幻觉与虚假弱测试。

## 一、五步对抗审计流程

1. **Step 1：脱离 `git diff` 的终态目标全量兑现盲验（反目标缩水与绿灯幻觉）**
   - **强制**按 [references/goal-fulfillment-audit.md](references/goal-fulfillment-audit.md) 派发全新独立只读 `research` 子代理（Role：`Goal-Fulfillment Auditor`，严禁作者自查替代），直接拿用户原始诉求 + 设计稿目标/反目标 + `plan-spec` 终态 DoD 对照最终全仓源码，完成**逐条兑现矩阵**、**全仓分子/分母量化率**、**未触达存量反差集**与**门禁 `baseline`/`allowlist`/`exempt`/漏扫目录底牌公示**。
2. **Step 2：完整定界与多轨独立只读并行审查**
   - 解析完整提交区间（`git log --stat <base>..HEAD`），**严禁**只盯最后一个 commit；
   - 改动跨 >1 端或 >15 个文件时，按端/轨道派发独立只读 `research` 子代理通读改动与周边真实宿主调用链，主控对全部 Critical 项回源码逐行复核。
3. **Step 3：跨文件运行时真相与安全越权对抗审计**
   - 沿真实宿主调用链追踪到底，完整对照涉及端规则（`.agents/rules/{rust-core,android-ui,android-testing,desktop-ui}.md`）与专项攻防清单 [references/security-and-runtime-checklist.md](references/security-and-runtime-checklist.md) 逐项排查（含换皮绕门禁、只写不读空转令牌与机械门禁自身反绕过）。
4. **Step 4：逐文件测试真实性审计（RF1–RF4 + 六阶真红灯自证 + `plan-spec` 核销）**
   - 对照 [writing-good-tests.md](../code-tdd/references/writing-good-tests.md) 四大红旗（RF1 同义反复助手 / RF2 绕过真入口 / RF3 测试环境失明 / RF4 变异失明与自我治愈断言）与 [references/red-test-and-lock-proof.md](references/red-test-and-lock-proof.md)（六阶真红灯带内自证、正交差分回退与弱断言审查）逐文件审查全部新增/修改测试，并逐题核销 `plan-spec` 前置测试题单。
5. **Step 5：补改回流二审并交棒 `check-verify` 无缓存全量实跑**
   - 若本轮审计发现并补改了任何代码/测试/文档，**必须先回流 `check-review-ask` 完成独立增量二审**；全部收口后调用 **`check-verify`** 执行受影响端无缓存全量实跑（Android 每个测试任务后必单独附 `--rerun`；5 大门禁无增量缓存默认全量执行），记录精确退出码与用例计数。

<HARD-GATE>
若 Step 1 存在任何**未经用户显式签字批准**的 `部分兑现` / `未兑现` 项、全仓覆盖率未达 `plan-spec` 终态 DoD、或未在台面公示的基线/豁免欠债，**严禁宣称“已完成”或交棒 `check-branch`**——必须停下补齐，或向用户亮明全部量化缺口重新定界签字后再继续。
</HARD-GATE>

## 二、强制报告格式（写入会话 Artifact）

写入 `<appDataDir>\brain\<conversation-id>\<topic>_audit.md`，必须包含 5 个部分：
0. **终态目标全量兑现矩阵与豁免/基线底牌表**（按 [references/goal-fulfillment-audit.md](references/goal-fulfillment-audit.md) 必填，明确给出 `GOAL_FULFILLED` 或 `BLOCKED_PARTIAL_FULFILLMENT` 裁决）；
1. **真实工程 vs. 失效 / 幻觉 / 平行死代码**（开发侧与测试侧分开点明）；
2. **按严重级别排列的问题清单**（`P0` / `P1` / `P2` / `P3`，带精确 `file:line`、跨文件运行时推演与闭环状态）；
3. **逐文件测试质量矩阵**（真实证明了什么 vs 触发的红旗与 `plan-spec` 题单核销）；
4. **无缓存实跑验证证据**（精确命令、退出码、套件与用例精确计数）。

## 三、红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “所有 Task 都 APPROVED、单测和 28 项门禁全 `EXIT=0` 了，就是完成了” | 子任务与门禁可能只覆盖缩水后的主路径或依赖 Ratchet 基线豁免，必须走 Step 1 反查全仓终态。 |
| “新 Token/接口已经有几处调用和单测，说明已收口” | 写了 3 处≠全仓收口，必须统计全仓分子/分母覆盖率，揪出大面积旁路残留。 |
| “`baseline.json` 没回退就行，不用专门列出来吓用户” | 隐瞒豁免与未扫描目录就是在制造绿灯幻觉，所有基线欠债与漏扫范围必须强制亮底牌。 |
