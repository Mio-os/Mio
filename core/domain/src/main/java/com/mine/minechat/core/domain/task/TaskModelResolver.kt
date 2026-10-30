package com.mine.minechat.core.domain.task

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.DEFAULT_CONTEXT_TOKENS
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig

/**
 * 「任务模型」解析：非聊天任务该用哪个模型，以及压缩的尺子分母（聊天模型的上下文窗口）。
 *
 * 解析序：会话 / 助手级覆盖 → 全局默认 → 未配置。目前只落会话快照（无会话时回退助手），
 * [globalDefault] 恒为 `""`；二期落全局默认层时只把真值喂进来 + 加设置 UI，调用点零改动。
 *
 * **铁律**：压缩引擎与一切调用点只准经本对象取模型，禁止直读 `assistant.compressModelId`。
 *
 * 「未配置」= `""`。调用方拿到 `""` 时的行为是明确定义的：压缩整体不可用（手动置灰、自动不触发），
 * **不回落聊天模型**——那会让压缩与聊天抢同一份额度与上下文，且用户无从察觉。
 */
object TaskModelResolver {

    /** 上下文压缩用哪个模型；`""` = 未配置。 */
    fun compressModelId(assistant: Assistant, globalDefault: String = ""): String =
        assistant.compressModelId.ifBlank { globalDefault }

    /** 会话快照口径：运行中的压缩只认会话 config，`""` = 该会话未配置，不回退助手。 */
    fun compressModelId(config: SessionConfig, globalDefault: String = ""): String =
        config.compressModelId.ifBlank { globalDefault }

    /**
     * 压缩的尺子分母：聊天模型那一行的上下文窗口。三态：
     *  - 模型存在且手填正数 ⇒ 用户值；
     *  - 模型存在但未手填（0）⇒ [DEFAULT_CONTEXT_TOKENS]（262000，不落库）；
     *  - 模型行查不到（未选 / 已删）⇒ `0`，压缩整体不可用。
     *
     * 分母是聊天模型的窗口，不是压缩模型的：二者常差十倍，用后者会把历史折得只剩皮毛。
     */
    fun chatWindowTokens(model: ModelInfo?): Int {
        if (model == null) return 0
        return model.contextTokens.takeIf { it > 0 } ?: DEFAULT_CONTEXT_TOKENS
    }
}