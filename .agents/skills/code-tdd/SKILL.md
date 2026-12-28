---
name: code-tdd
description: 在 Mio 中实现任何新功能或修复任何 Bug 时，于编写生产代码之前使用。
---

# Mio 真入口测试驱动开发（TDD）

**铁律：没有先看到失败的真入口测试，严禁写一行生产代码。**

本技能承担三阶段测试体系的**阶段二（编码中测试落地）**：直接承接 `plan-spec` 的前置测试题单，按先红后绿写完每条正向、边界与敌对负向用例，再交由 `check-anti-faking` 做真伪核验。

## 一、红 → 绿 → 重构循环

```mermaid
flowchart LR
  R["RED：写失败的真入口测试"] --> VR["运行确认因目标缺失而失败"]
  VR --> G["GREEN：写最小合规实现"]
  G --> VG["运行确认全绿且无回归"]
  VG --> RF["REFACTOR：保持全绿重构"]
  RF --> R
```

1. **RED（先写失败测试）**：
   - 先落地 `plan-spec` 对应的正向与敌对负向测试题（编写测试的质量红线见 [writing-good-tests.md](writing-good-tests.md)）；
   - 每个测试只聚焦一个清晰行为，命名直接说清场景与预期。
2. **验证红灯（绝不可跳过）**：
   - 必须实际运行测试并亲眼确认**失败原因正是目标能力或安全防线尚未实现**（不能把编译报错、拼写错或断言写反当红灯）；
   - 如果新测试一跑就绿，说明你在测已存在行为或断言无效，立刻改测试。
3. **GREEN（写最小合规实现）**：
   - 只写让测试变绿所需的最简代码，严守 `.agents/rules/` 与 `plan-spec` 契约；
   - **严禁**为了快速跑绿在单个工具或前端顺手加旁路 `if` 兜底，也不得顺手堆砌未要求的额外功能（YAGNI）。
4. **验证绿灯**：
   - 重跑新增测试 + 受影响模块测试，确认 0 失败、0 警告（Android Gradle 必带 `--rerun`）。
5. **REFACTOR（重构）**：
   - 仅在绿灯状态下消除重复、提炼清晰命名，每步重构后立刻复跑保持全绿。

> **越线回退铁律**：如果还没写测试就先写了生产代码——**删掉重写**，绝不留作“参考”或事后补测凑数。事后补测只会顺着你刚写的实现去测，永远测不出你漏掉的漏洞。

## 二、Mio 各端快速测试命令（Windows PowerShell 5.1）

- **Rust**：`cd core-rs; cargo test -p <crate> <test_name>`
- **Desktop / Web**：`cd desktop; pnpm.cmd test -- <test_file>`
- **Android**（必带 `--rerun`，不信 `UP-TO-DATE`）：`cd android; .\gradlew.bat :<module>:testDebugUnitTest --tests "<fqcn>" --rerun`（纯 JVM `:api:*` 模块用 `:test`）
- **门禁自测**：`python tools/test_gates.py` · `python tools/test_doc_gate.py`

## 三、红旗警报——冒出以下念头立刻停止

| 借口念头 | 真实情况 |
|---|---|
| “改动太简单，先写代码再补测试” | 事后补测证明的是“代码现在怎么跑”，不是“代码该怎么跑”，极易放过变异漏洞。 |
| “我先写完实现，留着当参考再写测试” | 删掉重来；保留实现等于直接跳过了红灯验证。 |
| “调一下内部 helper 或 mock 一下就能跑通” | 绕过真实生产入口的测试属于假绿灯，详见 [writing-good-tests.md](writing-good-tests.md)。 |
| “我已经手动试过没问题了” | 人工试一次无法回归、没有断言记录，不能替代自动化测试。 |
| “等所有功能写完再统一补测试” | 边写边红绿才最省时间；最后补测永远只会流于表面。 |
