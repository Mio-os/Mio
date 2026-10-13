package com.mine.minechat.core.network.chat

import com.mine.minechat.core.network.util.jsonObjectOrNull
import com.mine.minechat.core.network.util.jsonPrimitiveOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * Claude 思考类的 **beta 能力 → `anthropic-beta` 头**推导（2026-10-13，前缀绑定实测立项）。
 *
 * 为什么需要这个文件：官方把「思考块前缀绑定」与「进度更新摘要」都做成**字段 + beta 头成对**的开关——
 * `thinking.block_binding.prefix_mismatch_behavior` 与 `display:"updates"` **缺头即 400**
 * （官方原文：`That setting requires the \`thinking-binding-controls-2026-08-01\` value in the
 * \`anthropic-beta\` header.`）。而本项目的思考配置是**用户在模板里自由书写 JSON**，
 * 没有「beta 头」这个编辑面 ⇒ 用户照文档写对了字段，请求照样 400，且报错与被禁的写法混在一起难辨。
 *
 * 因此这里把「字段 ⇒ 头」的配对**一处收口**：模板里真的用了该字段才发对应头。
 * 不无条件发头 —— 头挂在每个 Claude 请求上会让不认该头的网关/中转站受牵连，
 * 而绝大多数用户的模板根本不碰这两个字段，不该为他们改变请求形状。
 *
 * ⚠ 真机实测边界（诚实记录）：Merge 网关**不透传 `anthropic-beta`**（拿「必须带头否则 400」的
 * `display:"updates"` 试验，无头也 200；bogus 头值同样 200），故本文件的配对逻辑
 * **只以官方文档为依据，未能端到端验证**；能验证的是「带头不影响请求被接受」（网关实测 200）。
 *
 * ⚠ **本特性对我方现状属「防将来」，而非「修当下」**：官方前缀检查伤的是「两次请求之间改动了
 * system / tools / 块之前的 messages」的集成；而我方工具回环（`ChatGenerationRunner`）
 * 自始至终**只向 messages 追加**（system 与 tools 在循环外算好一次），是官方点名的 append-only 形态
 * ⇒ 现状不触发该 400。本文件的真正价值：用户**手工在模板里**写 `block_binding` 时，
 * 不至于因为「没有头这个编辑面」而必然撞 400。
 */
internal object ClaudeBetaHeaders {

    /** 思考块前缀绑定 + `input_transformations` 回执（官方文档名 `thinking-binding-controls-2026-08-01`）。 */
    const val BLOCK_BINDING = "thinking-binding-controls-2026-08-01"

    /** `display:"updates"`（把有正文的思考块当进度更新渲染）所需。 */
    const val DISPLAY_UPDATES = "thinking-display-updates-2026-08-18"

    /**
     * 按 `extraBody`（= 用户模板渲染出的注入片段）推导所需 beta 头；
     * 一个都不需要 → null（**默认一个头都不发**）。
     *
     * 判据只看**字段在不在**（`block_binding` 是否对象、`display` 是否等于 `"updates"`），
     * 不看档位、不看模型 —— 与「错了让用户自己改，我们没错」的既有口径一致：不做模型级校验。
     */
    fun of(extraBody: JsonObject?): String? {
        val thinking = extraBody?.get("thinking")?.jsonObjectOrNull ?: return null
        val tokens = buildList {
            if (thinking["block_binding"]?.jsonObjectOrNull != null) add(BLOCK_BINDING)
            if (thinking["display"]?.jsonPrimitiveOrNull?.contentOrNull == "updates") add(DISPLAY_UPDATES)
        }
        return if (tokens.isEmpty()) null else tokens.joinToString(",")
    }
}
