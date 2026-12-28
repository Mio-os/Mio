---
name: plan-recon
description: 在 Mio 敲定技术契约或任务拆解之前，需要全仓测绘既有调用链、同类旁路入口、复用旧函数的隐藏假设与跨端影响面时使用。
---

# Mio 全仓侦察与旁路测绘

**核心原则：先摸清全仓真实地形，再定架构契约。本技能严格只读——绝不修改任何业务代码。**

## 一、触发条件与执行方式

满足任一条件时，必须在 `plan-spec` / `plan-tasks` 前执行：
- 改动波及 >3 个文件，或横跨 `core` / `desktop` / `android` 任意 2 端及以上；
- 涉及安全、权限、沙箱、文件系统、配置、技能、记忆、Hooks、MCP、插件桥或 SQLite；
- 计划复用既有底层辅助函数、样式/尺寸工具、DB 原语或远端仓库封装。

**执行方式**：单端少量文件在当前会话并发只读检索；涉及 2+ 端或 >10 个文件，按端派发独立只读子代理（`invoke_subagent(TypeName="research")`）并行测绘。

## 二、必产测绘表与规则对齐

1. 按涉及端先读取对应静态红线：[rust-core.md](../../rules/rust-core.md) · [android-ui.md](../../rules/android-ui.md) · [android-testing.md](../../rules/android-testing.md) · [desktop-ui.md](../../rules/desktop-ui.md)；
2. 严格按 [references/recon-tables.md](references/recon-tables.md) 填满 5 项《地形测绘表》（不适用项必须显式写 `不适用——<原因>`，禁止静默省略），写入本次设计/契约会话 Artifact；
3. 测绘完成后直接交棒 **`plan-spec`**（纯局部低风险改动可直接交 `plan-tasks`）。

## 三、红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “我知道这个函数怎么写的，不用点开看” | 凭印象复用旧函数是解引用误删、覆写风格契约与洗白安全键的头号元凶。 |
| “只改这一个工具/页面，其他同类不管” | 同类旁路入口往往共用同一攻击面或样式漏洞，必须全仓穷举。 |
| “边写代码边看调用链更快” | 写到一半发现旁路会迫使你打丑陋临时 `if` 补丁，返工十倍。 |
