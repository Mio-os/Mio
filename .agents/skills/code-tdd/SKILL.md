---
name: code-tdd
description: 在 Mio 中实现任何新功能或修复任何 Bug 时，于编写生产代码之前使用。
---

# Mio 真入口测试驱动开发（TDD）

**铁律：没有先看到失败的真入口测试，严禁写一行生产代码。**

本技能承担三阶段测试体系的**阶段二（编码中测试落地）**：承接 `plan-spec` 前置测试题先红后绿落地，写测前先读 [references/writing-good-tests.md](references/writing-good-tests.md) 与 [references/strict-development-rules.md](references/strict-development-rules.md)（严格开发准则、反过度工程、黄金快照与反假绿完整正反范本；写 Android 测试同时遵守 [android-testing.md](../../rules/android-testing.md)）。

## 一、红 → 绿 → 重构循环

```mermaid
flowchart LR
  R["RED：写失败的真入口测试"] --> VR["运行确认因目标缺失而红"]
  VR --> G["GREEN：写最小合规实现"]
  G --> VG["运行确认全绿零回归"]
  VG --> RF["REFACTOR：保绿重构"]
  RF --> R
```

1. **RED**：先落地正向与敌对负向真入口测试（**单测单行为 / 单轴断言**，命名直白标明“条件 + 期望”，优先对照既有三端黄金测试范本），亲眼确认**失败原因正是目标能力/防线缺失**（编译错或拼写错不算红灯；一跑就绿说明断言无效，立刻改测试；用条件谓词 `waitFor`/`waitUntil` 而非固定 `sleep`）。
2. **GREEN**：只写让测试变绿的最小合规代码，严守 `.agents/rules/` 与 `plan-spec` 契约，禁旁路 `if` 与 YAGNI 堆料。
   - **三端黄金断言纪律**：Rust 复杂结构对比优先 `pretty_assertions::assert_eq!` 且严禁 `unsafe { std::env::set_var(...) }`；Desktop 失败/未授权投影须覆盖 `res.ok === false`、`status == null`、`trusted === false` 三连；条件门控测试（如 `@gate` / 特性开关）须防失效门控永久跳过变成“过期门禁假绿”。
3. **验证、REFACTOR 与交棒复检**：重跑新增及受影响测试（Android 每个测试任务后必单独附 `--rerun`），验收硬标准为**全绿且 0 编译/测试警告**，达标后再保绿重构并复跑；Standard / Deep 级改动转绿后**必须交棒 `check-review-ask` 完成独立只读复检**（严禁跳回直接交差）。

<HARD-GATE>
**越线回退铁律**：没写测试就先写了生产代码——**删掉重写**，绝不留作“参考”或事后补测凑数。
</HARD-GATE>

## 二、快速定向测试命令（Windows PowerShell 5.1）

- **Rust**：`cd core; cargo test -p <crate> <test_name>`
- **Desktop / Web**：`cd desktop; pnpm.cmd test -- <test_file>`
- **Android（每个测试任务后必单独附 `--rerun`）**：`cd android; .\gradlew.bat :<module>:testDebugUnitTest --tests "<fqcn>" --rerun`（纯 JVM 模块用 `:test --rerun`；多个测试任务须逐一附 `--rerun`）
- **门禁自测**：`python tools/test_gates.py` · `python tools/test_doc_gate.py`

## 三、红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “改动太简单 / 先写实现留着参考再补测” | 事后补测只测既有实现、永远漏变异漏洞，必须删掉重来先红后绿。 |
| “调内部 helper 或 mock 一下就能跑通” | 绕开真入口等于假绿灯，详见 [references/writing-good-tests.md](references/writing-good-tests.md)。 |
| “手动试过没问题 / 等全写完统一补测” | 人工试跑无法回归，边写边红绿最省时间。 |
