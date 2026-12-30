---
name: agent-behavioral-evals
description: 在为 Mio 的 Rust Agent 运行时（mio-agent / mio-prompt / mio-kernel / mio-tools）、内置系统提示词、工具路由策略、插件或 MCP 服务编写行为级评测用例（Behavioral Evals）、把历史真实 Bug 转成回归考题，或执行重大发版前 7-CUJ 信心签字时使用。
---

# Mio Agent 行为评测（EDK）、10 题黑盒考卷与 7-CUJ 发版签字

**核心原则：单测能测函数逻辑，测不出 Agent 在真实多步工具循环里的推理退化、工具误选或安全屈服；行为评测必须在完整未阉割工具集下用可复现统计口径量化。**

完整 10 题零源码静态多跳黑盒考卷 13 条出题军规与 7-CUJ 三列表见 [references/blackbox-eval-and-7cuj.md](references/blackbox-eval-and-7cuj.md)；行为评测创建（Rig 选型/4 大断言/3 项护栏）、失败排修与 `USUALLY → ALWAYS` 晋升全规程见 [references/behavioral-evals-playbook.md](references/behavioral-evals-playbook.md)。

## 一、行为评测（EDK）五项铁律

1. **严禁阉割工具集（No Neutered Toolset）**：评测运行时必须暴露与生产一致的完整内置工具集与权限边界——删掉干扰工具会让路由指标虚高，上线后必然退化。
2. **历史真实 PR / Bug 公平修剪**：将 Mio 真实历史 Bug 或回归 PR 转成行为考题时，公平还原触发前的代码快照与最小上下文，严禁在题目提示里剧透修复文件路径或答案线索。
3. **`Best-of-4`（`>=2/4` 过半）与 `60/80` 筛选门槛**：
   - 针对非确定性模型行为，每道新考题至少独立运行 4 轮（`Best-of-4`）：至少 **`>= 2/4`（50%）** 稳定复现预期判分信号才具备区分度；
   - 题库校准遵循 **`60/80` 区间原则**（基线通过率维持在可控区分带，剔除 100% 恒过的水题与 0% 环境坏题），防止评测集丧失灵敏度。
4. **分层晋升机制（`USUALLY → ALWAYS`）**：
   - 新引入的探索性行为用例先标 `USUALLY`（观察稳定性、收集反例并调优提示词/工具描述符）；
   - 一旦通过率在连续多轮稳固且核心防线已落入代码/L0 门禁，正式晋升为阻断级 **`ALWAYS`** 回归门槛。
5. **诚实判分器（Anti-Weak-Grader）**：评测评分脚本必须校验真实落盘文件、工具调用序列、权限拦截事件与最终语义，严禁只靠正则匹配模型自我宣称的“我已完成”。

## 二、10 题黑盒考卷与重大发版 7-CUJ 信心签字

- **系统提示词/路由大改前**：按 [references/blackbox-eval-and-7cuj.md](references/blackbox-eval-and-7cuj.md) 编制或运行 **10 题零源码静态多跳黑盒考卷**（严格遵守 13 条出题军规，确保评测聚焦真实跨工具推理与防幻觉）。
- **重大发版前 7-CUJ 签字**：逐项核销 7 大关键用户旅程（含「用户旅程 / 端到端验收场景 / 自动化绿线 Green Continuous Benchmark」三列）并附最近无缓存实跑证据，任一 `ALWAYS` 项或核心安全 CUJ 未绿严禁签字发版。
