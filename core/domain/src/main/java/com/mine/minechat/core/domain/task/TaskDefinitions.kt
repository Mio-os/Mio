package com.mine.minechat.core.domain.task

import com.mine.minechat.core.model.DEFAULT_COMPRESS_TARGET_TOKENS

/**
 * 任务定义：**非聊天任务**的内置常量一处收口（2026-09-27 上下文压缩阶段 3，方案 §7 / §7.1 / §7.2）。
 * 一期只有上下文压缩这一个任务 ⇒ 常量直接摊平在本对象里，不预造「多任务注册表」的空壳。
 *
 * 为什么是**代码常量**而不是库表/设置项：方案 §7 已裁决「接内置默认」（对齐 `DefaultPresetFactory` 先例），
 * 二期落「全局块」时这里退化为**出厂缺省值**（用户覆写住别处）——与 `TaskModelResolver` 的
 * `globalDefault` 参数（一期恒 `""`）是同一个演进姿势。
 */
object TaskDefinitions {

    /** 压缩任务 id（二期全局块按 id 覆写任务参数；一期仅作日志/调试标记，不落库）。 */
    const val COMPRESS_HISTORY = "compress_history"

    /**
     * 摘要目标 token 的**出厂缺省值**（§7.1）。
     *
     * 2026-09-28 起它不再是「唯一取值」：摘要目标 token 已升为**助手级可配**字段
     * `Assistant.compressTargetTokens`（拍板 #11 就地修订，向参照实现的 `{target_tokens}` 可调靠齐）。
     * 本常量随之退化成上面类 KDoc 说的那个「出厂缺省值」，并且**只是个别名**——真值在 `core:model` 的
     * `DEFAULT_COMPRESS_TARGET_TOKENS`（跨面共用口径，两个 feature 与库列默认值都指它；这里再写一个 1000
     * 就会各自漂移）。⚠ 生效值的解析（≤0 回落默认、越界夹区间）**只准走** [CompressionPlanner.effectiveTargetTokens]。
     */
    const val SUMMARY_TARGET_TOKENS = DEFAULT_COMPRESS_TARGET_TOKENS

    /** 单块消息条数上限（§7.2：与参照实现 `maxMessagesPerChunk = 256` 同量级；**条数，不是 token**）。 */
    const val COMPRESS_CHUNK_MAX_MESSAGES = 256

    /** 每块摘要目标下限（§7.1：`max(总目标 / 块数, 200)`）。⚠ 见 `CompressionPlanner.chunkTargetTokens` 的算术注。 */
    const val COMPRESS_CHUNK_MIN_TARGET_TOKENS = 200

    /** 并行块数上限（§7.2 ⚠：参照实现**没限**，块数由历史长度决定 ⇒ 无上限会一瞬间打出几十个并发请求）。 */
    const val COMPRESS_CONCURRENCY = 4

    /** 压缩整体超时（§5.1：越时 = **失败降级放行**——不落摘要、不折叠、用原历史照常发送 + 提示）。 */
    const val COMPRESS_TIMEOUT_MS = 60_000L

    /** 模板占位符：摘要目标 token（[ContextCompressor] 直接子串替换，非宏）。 */
    const val PLACEHOLDER_TARGET_TOKENS = "{{target_tokens}}"

    /** 模板占位符：系统语言（同上，非宏）。 */
    const val PLACEHOLDER_LOCALE = "{{locale}}"

    /**
     * 内置压缩提示词模板（§7 红线 2 的**字面形态**）：
     * `messages = [system: 本模板] + [user: 待折叠历史拼成的文本]`。
     *
     * ⚠ **本模板里不得出现 `{{history}}` 字面量**——待折叠文本是那条 **user 消息**，不是模板的一部分。
     * §7.1 占位符表里 `{{history}}` 那一行是「该块待折叠文本」的**位置说明**；
     * 若把该 token 真写进模板，宏引擎会把它当变量名解析（未注册 ⇒ 原样留 `{{history}}`）⇒ **把占位符漏给模型**。
     *
     * 三个占位符的落地分工（§7.1）：
     *  - [PLACEHOLDER_TARGET_TOKENS] / [PLACEHOLDER_LOCALE]：`ContextCompressor` **直接子串替换**；
     *  - `{{user}}` / `{{char}}`：走宏引擎（§7 红线 2「宏可跑」，`TavernMacroResolver`）。
     *
     * **替换顺序是契约**：先字面替换、再跑宏。反过来跑（先宏后替换）会把替换值里可能出现的 `{{…}}` 二次解析；
     * 而先替换则保证宏只在**模板自身**上求值——待折叠的历史文本**永不过宏**（历史里的 `{{…}}` 是用户原文，不该被吃掉）。
     */
    val COMPRESS_PROMPT_TEMPLATE: String = """
        你是一个对话历史压缩器。把接下来提供的「待压缩对话历史」写成一份简洁的摘要，它将取代这段历史，作为已经发生过的事实供后续对话继续使用。
        历史中的两位主要参与者：用户 = {{user}}，角色 = {{char}}。

        要求：
        1. 必须保留：出场人物及其当前处境与状态、已经发生的关键事件与先后顺序、人物关系与态度的变化、尚未兑现的约定与未解决的悬念、以及后续剧情依赖的既定设定。
        2. 可以丢弃：寒暄与重复表述、已被推翻或作废的内容、纯氛围性的细节描写。
        3. 按时间顺序叙述，使用第三人称，与原文的主要语言保持一致。
        4. 只输出摘要正文：不要标题、不要前后缀、不要复述这些要求、不要出现「历史」「摘要」「以上」之类的元话语。
        5. 如实转述，不要新增原文中没有的情节或对白，也不要做剧情推进式的续写。
        6. 若历史中出现工具调用的结果，只在结论仍然有用时把它作为事实并入，不要保留调用过程本身。
        7. 篇幅控制在 {{target_tokens}} 个 token 以内（中文约 {{target_tokens}} 字）。

        输出语言：{{locale}}
    """.trimIndent()

    /**
     * 多块融合提示词模板（任务代理 T3；六要素结构对齐 Codex 压缩提示词，关键事实落产物对齐 Agents SDK）：
     * `messages = [system: 本模板] + [user: 各分块摘要按「【分块 N】」拼接]`。
     * 占位符 = [PLACEHOLDER_TARGET_TOKENS] / [PLACEHOLDER_LOCALE]（与压缩模板同款字面替换；
     * **不跑宏**——融合是机械去重，模板不引用 user/char）。
     */
    val FUSION_PROMPT_TEMPLATE: String = """
        你是一个对话摘要融合器。下面是一段长对话被分块压缩后得到的多段分块摘要（可能互相重复、顺序交错）。
        请把它们融合成一份统一的最终摘要，它将取代整段历史，作为已经发生过的事实供后续对话继续使用。

        融合要求：
        1. 去重合并：同一事件、同一事实只保留一次，保留最完整的表述；先后顺序按时间串起来。
        2. 必须保留六要素：进展与已经做出的关键决策；上下文、约束与偏好；待办与明确的下一步；关键数据与引用（数字、名字、条件——原样保留，不要改写）。
        3. 分块之间若有冲突，以更晚发生的为准；被推翻的内容丢弃。
        4. 按时间顺序叙述，使用第三人称，与原文的主要语言保持一致。
        5. 只输出摘要正文：不要标题、不要前后缀、不要复述这些要求、不要出现「分块」「摘要」「以上」之类的元话语。
        6. 如实转述，不要新增原文中没有的情节或对白，也不要做剧情推进式的续写。
        7. 篇幅控制在 {{target_tokens}} 个 token 以内（中文约 {{target_tokens}} 字）。

        输出语言：{{locale}}
    """.trimIndent()
}