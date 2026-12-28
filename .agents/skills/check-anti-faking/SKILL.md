---
name: check-anti-faking
description: 面向 Mio（Rust 核心、Desktop/Tauri、Android/Compose 与契约代码生成）的对抗式跨文件运行时真相、安全越权与测试真伪深度审计。在宣称多提交特性/安全/性能批次完成前、打包发版前，或被要求“深度评估 / 检查有没有掺假 / 查漏洞越权”时使用。
---

# Mio 对抗式深度安全与反掺假审计

**核心原则：测试全绿只能证明已有断言没挂，绝不能证明功能在真实运行时真的成立、没有越权漏洞、或测试没有掺假。**

本技能承担三阶段测试体系的**阶段三（测试真伪反查与对抗复检）**，通过跨文件动态链路推演与无缓存复验揪出空操作代码、运行时幻觉与虚假弱测试。

## 一、四步对抗审计流程

1. **Step 1：完整定界与多轨独立只读并行审查**
   - 解析完整提交区间（`git log --stat <base>..HEAD`），**严禁**只盯最后一个 commit；
   - 改动跨 >1 端或 >15 个文件时，按端/轨道派发独立只读 `research` 子代理通读改动与周边真实宿主调用链，主控对全部 Critical 项回源码逐行复核。
2. **Step 2：跨文件运行时真相与安全越权对抗审计**
   - 沿真实宿主调用链追踪到底，完整对照涉及端规则（`.agents/rules/{rust-core,android-ui,android-testing,desktop-ui}.md`）与专项攻防清单 [references/security-and-runtime-checklist.md](references/security-and-runtime-checklist.md) 逐项排查（含换皮绕门禁、只写不读空转令牌与机械门禁自身反绕过）。
3. **Step 3：逐文件测试真实性审计（RF1–RF4 + `plan-spec` 核销）**
   - 对照 [writing-good-tests.md](../code-tdd/references/writing-good-tests.md) 四大红旗（RF1 同义反复助手 / RF2 绕过真入口 / RF3 测试环境失明 / RF4 变异失明与自我治愈断言）逐文件审查全部新增/修改测试，并逐题核销 `plan-spec` 前置测试题单。
4. **Step 4：交棒 `check-verify` 无缓存全量实跑**
   - 全部修复收口后调用 **`check-verify`** 执行受影响端无缓存全量实跑（Android 每个测试/门禁任务后单附 `--rerun`），记录精确退出码与用例计数。

## 二、强制报告格式（写入会话 Artifact）

写入 `<appDataDir>\brain\<conversation-id>\<topic>_audit.md`，必须包含 4 个部分：
1. **真实工程 vs. 失效 / 幻觉 / 平行死代码**（开发侧与测试侧分开点明）；
2. **按严重级别排列的问题清单**（Critical / Important / Minor，带精确 `file:line`、跨文件运行时推演与闭环状态）；
3. **逐文件测试质量矩阵**（真实证明了什么 vs 触发的红旗与 `plan-spec` 题单核销）；
4. **无缓存实跑验证证据**（精确命令、退出码、套件与用例精确计数）。
