package com.mine.minechat.core.domain.task

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.DEFAULT_CONTEXT_TOKENS
import com.mine.minechat.core.model.ModelInfo

/**
 * 「任务模型」解析——从助手配置里取**非聊天任务**（一期只有上下文压缩）该用哪个模型，
 * 以及**压缩的尺子分母**（聊天模型的上下文窗口）。
 *
 * 三级：**助手级覆盖 → 全局默认 → 未配置**。一期只落助手级，[globalDefault] 恒为 `""`；
 * 二期落地全局默认层时，调用方把 DataStore 里的真值喂进 [globalDefault] + 加设置 UI 即可，
 * **引擎与一切调用点零改动**（这正是把解析收成一个函数的原因）。
 *
 * ★ **铁律**：压缩引擎与一切调用点**只准经本对象取模型**，禁止直读 `assistant.compressModelId`
 * （直读 = 二期落全局层要满仓库改，且必然漏几处——漏掉的那处表现为「配了全局默认却有个入口不生效」）。
 *
 * 「未配置」的判定口径与 `Assistant` 各软引用先例一致：`""` = 未配置。
 * 调用方拿到 `""` 时的行为是**明确定义**的：压缩功能整体不可用（手动入口置灰 + 可读提示、自动不触发），
 * **不是**回落到聊天模型——压缩用主模型会让「压缩」与「聊天」抢同一份额度和上下文，且用户无从察觉。
 */
object TaskModelResolver {

    /** 上下文压缩用哪个模型；返回 `""` = 未配置（压缩不可用，调用方负责置灰/不触发）。 */
    fun compressModelId(assistant: Assistant, globalDefault: String = ""): String =
        assistant.compressModelId.ifBlank { globalDefault }

    /**
     * **压缩的尺子分母**（唯一入口，2026-09-29 新增 → `design/功能/自动压缩/方案.md` §3.4）：
     * 取**聊天模型**（`Assistant.modelId` 那一行）的上下文窗口 token 数。
     *
     * 三态口径（2026-10-22 用户令「所有模型统一 262000，个别自己配」）：
     *  - 模型存在且手填正数 ⇒ **用户值优先**；
     *  - 模型存在但未手填（0）⇒ **默认 [DEFAULT_CONTEXT_TOKENS] = 262000**（不落库，仅消费侧兜底）；
     *  - 模型行查不到（未选 / 已删）⇒ `0`，压缩整体不可用（手动自动都拦）。
     *
     * ⚠ 分母是**聊天模型**的窗口，不是压缩模型的：二者常差十倍（200k 聊天 + 4k 压缩是最常见组合），
     * 拿压缩模型当分母 = 保留段按 4k 算 ⇒ 200k 的历史被折得只剩皮毛（静默、且看起来像「压缩坏了」）。
     */
    fun chatWindowTokens(model: ModelInfo?): Int {
        if (model == null) return 0
        return model.contextTokens.takeIf { it > 0 } ?: DEFAULT_CONTEXT_TOKENS
    }
}
