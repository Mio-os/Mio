package com.mine.minechat.core.network.chat

import com.mine.minechat.core.network.util.jsonObjectOrNull
import com.mine.minechat.core.network.util.jsonPrimitiveOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull

// Claude 思考类 beta 能力 → anthropic-beta 头的配对推导：模板真的用了该字段才发对应头，默认不发
internal object ClaudeBetaHeaders {

    // 思考块前缀绑定 + input_transformations 回执
    const val BLOCK_BINDING = "thinking-binding-controls-2026-08-01"

    // display:"updates"（思考块当进度更新渲染）所需
    const val DISPLAY_UPDATES = "thinking-display-updates-2026-08-18"

    // 按 extraBody（用户模板渲染片段）推导所需 beta 头；判据只看字段在不在，一个都不需要 → null
    fun of(extraBody: JsonObject?): String? {
        val thinking = extraBody?.get("thinking")?.jsonObjectOrNull ?: return null
        val tokens = buildList {
            if (thinking["block_binding"]?.jsonObjectOrNull != null) add(BLOCK_BINDING)
            if (thinking["display"]?.jsonPrimitiveOrNull?.contentOrNull == "updates") add(DISPLAY_UPDATES)
        }
        return if (tokens.isEmpty()) null else tokens.joinToString(",")
    }
}
