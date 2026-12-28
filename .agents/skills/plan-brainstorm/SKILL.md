---
name: plan-brainstorm
description: 在 Mio 中开展任何新功能、行为变更、跨端改造、重构或架构决策之前，尚未拍板需求方向与大方案时使用。
---

# 需求审讯与方案拍板

写代码之前，先把**用户真正想要什么、为什么做、选哪条大路子**对齐。本技能只管方向与方案拍板；调用链测绘交 `plan-recon`，架构契约交 `plan-spec`，任务拆解交 `plan-tasks`。

## 一、四步流程

1. **先读现状，再开口提问**：先读用户提到的文档与最直接关联代码及对应端 `.agents/rules/`；绝不问仓库已有答案的问题，绝不推翻用户已拍板决定。
2. **澄清意图并单条呈现 2–3 套备选方案**：
   - 极小且零歧义改动（如单行文案）：简短确认后直接处理；
   - 其余任务：每次只问 1 个会改变产物的关键问题；搞清“为什么”后，**落笔写设计稿前必须单条消息摆出 2–3 套可行方案**（取舍、推荐及理由）等待用户拍板；
   - 一次性探路原型（Spike）仅在用户明确同意时做，用完即扔，转正须重走本门禁。
3. **落盘设计 Artifact**：按 [references/design-doc-template.md](references/design-doc-template.md) 写入会话 Artifact（`<appDataDir>\brain\<conversation-id>\<topic>_design.md`，严禁写入 `docs/superpowers/`）；小改动用简版跳过第四步。
4. **设计清晰度盲查（仅正式特性/跨端/重构）**：交付用户前，用 `invoke_subagent(TypeName="research")` 填 [references/builder-check-prompt.md](references/builder-check-prompt.md) 做只读盲查；已有答案直接补写，Minor 代定并标明，需拍板项合并一条消息交用户确认。

<HARD-GATE>
在用户明确批准设计文档之前，**严禁编写任何生产代码、脚手架或调用任何 `code-*` 技能**（仅允许只读调研、用户明确跳过设计或明确授权一次性 Spike）。

批准后流向：跨模块/跨端/安全/存储/配置/协议变更 → `plan-recon` → `plan-spec` → `plan-tasks`；纯局部小改动 → `plan-tasks`。
</HARD-GATE>

## 二、红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “先丢一份功能菜单让用户选吧” | 菜单框死思路，先让用户说明真实意图。 |
| “聊完了直接写设计稿 / 用户说‘不错’就写代码” | 必须先单条摆出 2–3 套方案拍板，再等已落盘设计文档获批。 |
| “把代码安全复检也塞进头脑风暴吧” | 安全契约归 `plan-spec`，代码对抗审计归 `check-anti-faking`。 |
| “探路原型能跑了，顺着继续盖楼吧” | 留用原型属于新需求，必须重新过本门禁。 |
