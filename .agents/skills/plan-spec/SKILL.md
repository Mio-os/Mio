---
name: plan-spec
description: 在 Mio 方案方向确定、完成代码侦察后，于拆解任务和编写代码之前锁定架构契约、安全边界、跨端协议与前置测试题时使用。
---

# Mio 架构契约、安全边界与前置测试题

**核心原则：在编码前用强类型唯一咽喉与前置负向测试题把越权、旁路、跨端漂移和假测试彻底锁死。**

本技能承担三阶段测试体系的**阶段一（前置测试题设计）**——产出的测试题单直接交接给 `code-tdd` 先红后绿落地，并由 `check-anti-faking` 逐题核销。

## 一、落盘要求与规则对齐

1. **保存位置**：写入会话 Artifact（`<appDataDir>\brain\<conversation-id>\<topic>_spec.md`），严禁写入 `docs/superpowers/`；长期重大决策按 `skill-author` 另写 ADR。
2. **先读对应端红线（零复述）**：按涉及端读取 [rust-core.md](../../rules/rust-core.md) · [android-ui.md](../../rules/android-ui.md) · [android-testing.md](../../rules/android-testing.md) · [desktop-ui.md](../../rules/desktop-ui.md)。
3. **填满 7 项硬契约槽位与四项实证卫生纪律**：读取 [references/spec-slots.md](references/spec-slots.md) 逐项填写（确属不适用时显式写 `不适用——<一句话原因>`，禁止静默留空）：
   - ① 唯一权威咽喉与强类型边界（多端/多层重构优先采用**自顶向下剥桩**，明确同步鉴权/状态判定边界禁混入不可控异步副作用）
   - ② Rust 单源裁决与三端投影契约（显式分离 `files_to_modify` 生产路径与 `test_files` 测试路径，所有引用路径须经磁盘实查核验真实存在）
   - ③ 并发、幂等、TOCTOU 与生命周期契约（如含一次性 Spike，须明示**执行状态 vs 实测结论**，严禁把未跑 Spike 写成既定事实）
   - ④ 敌对输入与跨平台差异矩阵（Fail-Closed，含 PowerShell / Shell 传参防转义陷阱如禁用脆弱 `\'` 拼串）
   - ⑤ 阶段一前置测试题单（正向 + 边界 + 可杀变异敌对负向）
   - ⑥ L0 门禁沉淀评估（若新增/升级门禁，遵循 [write-hook-or-gate.md](../skill-author/references/write-hook-or-gate.md)）
   - ⑦ 终态完成标准（DoD）与全仓量化核销口径（含覆盖率分子/分母指标与显式允许的非目标/豁免边界，交由 `check-anti-faking` Step 1 逐条核销）

<HARD-GATE>
凡涉及跨端、权限/安全、存储、配置、技能或协议变更，上述契约与前置测试题单**未经用户确认**，严禁进入 `plan-tasks` 拆解与编码。
</HARD-GATE>

## 二、红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “安全校验顺手在前端和后端各写一句就行了” | 三端各写一遍必然漂移，裁决权必须 100% 锁死在单源咽喉。 |
| “测试题等写完代码再补吧” | 事后补测只会顺着已有实现写正向用例，漏掉全部越权与变异盲区。 |
| “用可选空串方便兼容旧调用 / 留个 TODO 以后补” | 契约里的可空后门与 TODO 等于给编码期开旁路绿灯，必须现在封死或显式列入非目标。 |
| “本机是 Windows，Unix/Android 差异先不管” | 跨平台路径、`errno` 与测试存储差异已多次在 Windows 绿灯下埋雷，必须在契约期显式标明。 |
