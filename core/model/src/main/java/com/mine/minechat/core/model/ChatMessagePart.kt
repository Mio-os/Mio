package com.mine.minechat.core.model

/**
 * 消息内容块（多段式）：一条消息由多个 part 按序组成，每个 part 对应一种「渲染容器」。
 * 骨架期只建模容器本身（思考/正文/工具）；富文本（Markdown / 代码高亮 / 公式等）后续挂到 [Text] 再解析。
 */
sealed interface ChatMessagePart {

    /** 思考内容块：渲染为可折叠的「思考容器」。[createdAt]/[finishedAt] 记录该段思考的起止（对齐 MR Reasoning），
     *  [finishedAt] == null 表示仍在思考（生成中）。唯一来源 = 上游原生思考字段（[ChatStreamEvent.ThinkingDelta]）。
     *
     * [signature] = **Claude 加密签名**（`signature_delta` 原样串，2026-10-28 补）：Claude 硬要求历史 thinking 块
     * 必须带原始签名回传（`{type:"thinking", thinking, signature}`），缺了要么 400、要么被降级。
     * 其它协议恒 null（无此字段）。 */
    data class Thinking(
        val content: String,
        val createdAt: Long = 0L,
        val finishedAt: Long? = null,
        val signature: String? = null,
    ) : ChatMessagePart

    /** 正文纯文本块：直接打印，暂不解析 Markdown。 */
    data class Text(val content: String) : ChatMessagePart

    /** 工具调用/结果块：渲染为「工具容器」——工具名 + 调用入参 JSON（[arguments]）+ 结果文本（[content]）。
     *  [running] == true 表示已发起但响应未回（UI 呼吸高亮加载态）；仅存在于流式过程中，落库恒为 false。
     *
     * [toolCallId] = **服务商原样调用 id**（`call_xxx` / `toolu_xxx`，2026-10-28 补）：跨任务原样回传时
     * `tool_use ↔ tool_result` 的配对键，三家协议都靠它认对。null = 老行/未回报（回读侧按消息 id 派生）。 */
    data class Tool(
        val name: String,
        val content: String = "",
        val arguments: String = "",
        val running: Boolean = false,
        val toolCallId: String? = null,
    ) : ChatMessagePart

    /** 图片附件：`file://` 地址（复制进应用私有目录后的路径；base64 压缩与编码在 network 层进行）。 */
    data class Image(val url: String) : ChatMessagePart

    /** 文件附件：`file://` 地址 + 显示文件名（内容在提示词管线按 text 转成文本；Office 专项解析后续接入）。 */
    data class Document(val url: String, val fileName: String) : ChatMessagePart

    /**
     * 上下文压缩摘要块（2026-09-27 立项，见 `design/功能/上下文压缩/方案.md`）：一条**真树上的消息行**
     * （`role` 恒 `Assistant`）里唯一的 part，语义 = 「[foldedFromId]～[foldedToId] 这段历史已折叠成 [content]」。
     *
     * 树形态（压缩写入时一次成型）：摘要行插在**被折叠段末条之后**，并把「接着要保留的那条」重挂到自己名下
     * ⇒ 链变成 `… → foldedToId → 摘要 → 后续`。摘要因此是树上一等节点，**分叉/切版本零特殊处理**。
     * 「折叠」体现在**读取窗口**（prompt 组装与分页都从最新摘要起算，见 `ChainWindow`），
     * 而不是把老行从树里摘掉——老行不删（`parent_id` 链会断），且老消息仍可被分页往回翻。
     *
     * [foldedFromId]/[foldedToId] = 被折叠区间的首/末消息 id（供「展开」还原与「已折叠 N 条」显示）；
     * 摘要用的模型落在 `message.model_id`（与其他消息同列，不在此重复）。
     *
     * ⚠ 落库后回读依赖 `MessageRepositoryImpl.toPart` 认识 `"summary"` 这个 type 字面量；
     * 旧版 APK 回读同一库时该分支缺失（`else -> null`）⇒ 摘要 part **静默消失**（行仍在库）。
     */
    data class Summary(
        val content: String,
        val foldedFromId: String,
        val foldedToId: String,
        val createdAt: Long = 0L,
    ) : ChatMessagePart
}