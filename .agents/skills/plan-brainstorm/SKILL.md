---
name: plan-brainstorm
description: 在 Mio 中开展任何新功能、行为变更、跨端改造、重构或架构决策之前，尚未拍板需求方向与大方案时使用。
---

# 需求审讯与方案拍板

写代码之前，先把**用户真正想要什么、为什么做、选哪条大路子**对齐。本技能只管方向与方案拍板；调用链测绘交 `plan-recon`，架构契约交 `plan-spec`，任务拆解交 `plan-tasks`；需协作起草大型规格书、PRD、决策文档或 RFC 时，按 [references/doc-coauthoring-workflow.md](references/doc-coauthoring-workflow.md) 执行三阶段文档共创工作流。

## 一、四步流程

1. **只读规划边界——先读现状与历史决策，二分可查事实 vs 用户偏好**：本阶段严格只读（不改生产代码）；先读用户提到的文档、相关源码、就近 `README.md`、对应端 `.agents/rules/` 及 `docs/adr/README.md`；**绝不拿仓库可查事实反问用户**，只针对真正影响产物的用户偏好、未知项（Unknown-First）或不可逆权衡提问；绝不无新证据重提已被否决或已划入 `Out of Scope` 的旧路线；**发现隐藏冲突或更简路径时，直接主动摊开说明**。
2. **按歧义程度直行或澄清**：
   - **明确无分叉任务（用户已拍板方向，或 Lightweight 局部改动）**：直接进入 `plan-recon`/`plan-tasks` 或实施，**严禁**机械索要“请先选方案 1/2/3”或“要不要先设计清楚”；
   - **存在实质架构分叉或不可逆权衡**：每次只问 1 个会改变产物的关键问题；代填的默认值当面标明；仅在确实存在路线抉择时，单条消息摆出 2–3 套方案（取舍、推荐及理由）等待拍板；必要时以结构化 `<proposed_plan>` / 行内批注与用户共创收敛；
   - 一次性探路原型（Spike）仅在用户明确同意时做，用完即扔，转正须重走契约评审。
3. **落盘设计 Artifact**：按工作体量定形态（**推进中若体量膨胀须停下升级**；**彼此独立的多个需求拆开逐个拍板**），按 [references/design-doc-template.md](references/design-doc-template.md) 写入会话 Artifact（`<appDataDir>\brain\<conversation-id>\<topic>_design.md`，严禁写入 `docs/superpowers/`）；小改动用简版跳过第四步。
4. **设计清晰度盲查与零上下文新鲜读者检验（仅正式特性/跨端/重构）**：交付用户前，用 `invoke_subagent(TypeName="research")` 填 [references/builder-check-prompt.md](references/builder-check-prompt.md) 做只读盲查（以零前序上下文的新鲜读者视角检验假设缺口、行内术语漂移与不可执行项）；已有答案直接补写，Minor 代定并标明，需拍板项合并一条消息交用户确认。

<HARD-GATE>
仅当任务存在**未拍板的需求方向、跨端/持久化不可逆架构分叉**时，才须在设计文档获批前阻断编写生产代码；若用户已给出明确可执行目标且无不可逆分叉，直接顺流进入 `plan-recon` / `plan-spec` / `plan-tasks` 或编码，严禁以“先设计清楚”为由空转反问。
</HARD-GATE>

## 二、红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “先丢一份功能菜单让用户选吧” | 菜单框死思路，先让用户说明真实意图。 |
| “聊完了直接写设计稿 / 用户说‘不错’就写代码” | 必须先单条摆出 2–3 套方案拍板，再等已落盘设计文档获批。 |
| “把代码安全复检也塞进头脑风暴吧” | 安全契约归 `plan-spec`，代码对抗审计归 `check-anti-faking`。 |
| “探路原型能跑了，顺着继续盖楼吧” | 留用原型属于新需求，必须重新过本门禁。 |
