package com.mine.minechat.core.domain.task

/**
 * 非聊天任务的内置常量一处收口（当前只有上下文压缩）。
 *
 * 用代码常量而非库表 / 设置项：接内置默认，出厂值在此，用户覆写住配置层。
 */
object TaskDefinitions {

    /** 压缩任务 id（日志 / 调试标记，不落库）。 */
    const val COMPRESS_HISTORY = "compress_history"

    /**
     * 摘要目标的兜底值。真正的摘要目标 = 折叠区 ÷ 压缩比（[CompressionPlanner.targetTokensFor]），
     * 本常量只服务 [CompressionPlanner.chunkTargetTokens] 的默认参数。
     */
    const val SUMMARY_TARGET_TOKENS = 1000

    /** 单块消息条数上限（条数，不是 token）。 */
    const val COMPRESS_CHUNK_MAX_MESSAGES = 256

    /** 每块摘要目标下限（`max(总目标 / 块数, 本值)`）。 */
    const val COMPRESS_CHUNK_MIN_TARGET_TOKENS = 200

    /** 并行块数上限：无上限会一瞬间打出几十个并发请求。 */
    const val COMPRESS_CONCURRENCY = 4

    /** 压缩整体超时；超时 = 失败降级放行（不落摘要、不折叠、原历史照常发送 + 提示）。 */
    const val COMPRESS_TIMEOUT_MS = 60_000L

    /** 模板占位符：摘要目标 token（[ContextCompressor] 直接子串替换，非宏）。 */
    const val PLACEHOLDER_TARGET_TOKENS = "{{target_tokens}}"

    /** 模板占位符：系统语言（同上，非宏）。 */
    const val PLACEHOLDER_LOCALE = "{{locale}}"

    /**
     * 内置压缩提示词模板：`messages = [system: 本模板] + [user: 待折叠历史拼成的文本]`。
     *
     * 本模板里**不得出现 `{{history}}` 字面量**——待折叠文本是那条 user 消息，不是模板的一部分；
     * 写进来会被宏引擎当变量名解析，未注册即原样漏给模型。
     *
     * 占位符分工：[PLACEHOLDER_TARGET_TOKENS] / [PLACEHOLDER_LOCALE] 由 `ContextCompressor` 直接子串替换，
     * `{{user}}` / `{{char}}` 走宏引擎。
     *
     * **替换顺序是契约**：先字面替换、再跑宏。反过来会把替换值里的 `{{…}}` 二次解析；
     * 先替换则保证宏只在本模板上求值——待折叠的历史文本永不过宏。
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
     * 多块融合提示词模板：`messages = [system: 本模板] + [user: 各分块摘要按「【分块 N】」拼接]`。
     * 占位符同压缩模板（字面替换，**不跑宏**——融合是机械去重，不引用 user/char）。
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