package com.mine.minechat.core.domain.variable

import com.mine.minechat.core.model.VariableUpdateStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * 变量更新引擎 —— 一楼一次更新的**全部纯计算**（无 IO、无 Android 依赖，可直接 JVM 单测）。
 *
 * ## 一次调用的完整链路
 * 1. [VariableMarkup.scan] 扫标记块、遮蔽补丁块与思考区；
 * 2. 补丁块 → [JsonPatchDialect] 命令；正文 → [CommandExtractor] 脚本命令；
 * 3. 两路**按原文偏移归并排序**（`sourceIndex`），因为 `set` 与 `add` 对同一路径的先后会改变结果；
 * 4. [CommandExecutor] 逐条执行，失败跳过继续；
 * 5. 折算状态并序列化新快照。
 *
 * ## 调用方的两条契约（不在本类里做，故意的）
 * - **宏替换在进本类之前完成**：MVU 是先 `substitudeMacros` 再提命令（`update_variables.ts:856-860`），
 *   所以调用方要先把 `{{...}}` 展开再传进来。本类保持纯函数，宏引擎与它零耦合。
 * - **基准快照由调用方解析**：该楼要继承哪一份 `stat_data`（最近祖先）是**存储层**的事
 *   （`MessageVariableDao.findNearestWithData`），本类只接受一个字符串。
 *
 * ## 状态折算（[VariableUpdateStatus]）
 * | 情形 | 状态 |
 * |---|---|
 * | 一条命令都没解析出来，且没有任何更新块/补丁块 | [VariableUpdateStatus.NoCommands]（正常态） |
 * | 一条命令都没解析出来，但有块（有块无有效命令） | [VariableUpdateStatus.ParseError] |
 * | 上一份快照不是合法 JSON | [VariableUpdateStatus.ParseError] |
 * | ≥1 条执行成功且零拒绝 | [VariableUpdateStatus.Ok] |
 * | ≥1 条执行成功但有拒绝 | [VariableUpdateStatus.Partial] |
 * | 有命令但一条都没执行成功 | [VariableUpdateStatus.ParseError] |
 *
 * ## 为什么这个对象是 public 而解析层全是 internal
 * 本类是**模块对外的唯一入口**（`core:repository` 的接线层与 `feature:chat` 的初始化器要调它）；
 * `internal` 在 Kotlin 里是「编译单元可见」，跨 Gradle 模块等同于私有，所以公开面收在这一个对象里
 * （[apply] 的 [Result] 与 [initialize] 的 [InitSource]/[InitResult]）。
 */
object VariableEngine {

    /**
     * @param statData 新快照的 JSON 文本；**null = 不写新行**（该楼沿用祖先快照 / 事故留痕）
     * @param rejections 逐条被拒原因（诊断用，落 `raw_update` 之外的可见留痕）
     * @param rawUpdate 更新块原文（含标签），供逐楼重演
     */
    data class Result(
        val statData: String?,
        val status: VariableUpdateStatus,
        val rejections: List<String>,
        val rawUpdate: String,
    )

    fun apply(previousStatData: String?, rawText: String, strictSet: Boolean = false): Result {
        val scan = VariableMarkup.scan(rawText)

        val patchCommands = scan.patchBlocks.flatMap { block ->
            JsonPatchDialect.toCommands(
                patchText = rawText.substring(block.contentStart, block.contentEnd),
                sourceIndex = block.contentStart,
            )
        }
        val scriptCommands = CommandExtractor.extract(scan.visible, rawText)
        val commands = (patchCommands + scriptCommands).sortedBy { it.sourceIndex }

        if (commands.isEmpty()) {
            // ⚠ 只有**更新块**算事故：MVU 对「补丁块合法但全是未知 op」（如 copy/test）是**静默丢弃、
            // 不报错**（`extractJsonPatch` 无 default 分支，`:373-425`），而 `<UpdateVariable>` 里
            // 挑不出有效命令才是它明确报错的那一类。
            return if (scan.updateBlocks.isNotEmpty()) {
                Result(null, VariableUpdateStatus.ParseError, listOf("有更新块但没解析出任何有效命令"), scan.rawUpdate)
            } else {
                Result(null, VariableUpdateStatus.NoCommands, emptyList(), scan.rawUpdate)
            }
        }

        val document = parseDocument(previousStatData)
            ?: return Result(null, VariableUpdateStatus.ParseError, listOf("上一份变量快照不是合法 JSON"), scan.rawUpdate)

        val batch = CommandExecutor.execute(document, commands, strictSet)
        val status = when {
            batch.applied == 0 -> VariableUpdateStatus.ParseError
            batch.rejections.isNotEmpty() -> VariableUpdateStatus.Partial
            else -> VariableUpdateStatus.Ok
        }
        // 一条都没成功 ⇒ 不写新快照（宁可不写、绝不错写）；拒绝原因照样带出去留痕
        val statData = if (batch.applied == 0) null else encode(batch.document)
        return Result(statData, status, batch.rejections, scan.rawUpdate)
    }

    /** null / 空白 = 全新文档（首次更新）；解析不出对象根也接受（MVU 的 `stat_data` 允许被整体替换成任意 JSON）。 */
    private fun parseDocument(previousStatData: String?): JsonElement? {
        val text = previousStatData?.trim()
        if (text.isNullOrEmpty()) return JsonObject(emptyMap())
        return runCatching { Json.parseToJsonElement(text) }.getOrNull()
    }

    private fun encode(document: JsonElement): String = Json.encodeToString(JsonElement.serializer(), document)

    // ===== [initvar] 初始化（`variable_init.ts` 的纯函数移植，细则见 InitVarLoader）=====

    /** 一份初始值来源 = 一条世界书条目（[content] 为原文，宏未过——[resolve] 在剥壳之后才跑）。 */
    data class InitSource(val bookId: String, val title: String, val content: String)

    /**
     * @param statData 合并出的初始 `stat_data`；空串 = 有来源但全军覆没（[InitResult.status] 为
     *   `ParseError`），写行保可见
     * @param initializedLorebooks 账本（MVU `initialized_lorebooks` 同义，JSON 对象文本、键 = 书 id）
     */
    data class InitResult(
        val statData: String,
        val status: VariableUpdateStatus,
        val initializedLorebooks: String,
        val rawUpdate: String?,
    )

    /**
     * 链根初始化（开场白刚落库时调）：`[initvar]` 世界书条目 + 开场白级块 + 开场白更新块 → 初始快照。
     *
     * 与 [apply] 的契约差异：条目内容是**原文**（`resolve` 在这里跑，对齐 MVU :282 的
     * `substitudeMacros` 时机）；[greetingText] 则应**已过宏**（开场白播种时本来就逐条解析过）。
     * 返回 null = 无任何来源（不写行）。语义逐条对照 `variable_init.ts`，见 `InitVarLoader` KDoc。
     */
    fun initialize(
        greetingText: String,
        globalSources: List<InitSource>,
        privateSources: List<InitSource>,
        resolve: (String) -> String,
    ): InitResult? = InitVarLoader.load(
        greetingText = greetingText,
        globalSources = globalSources.map { InitVarLoader.Source(it.bookId, it.title, it.content) },
        privateSources = privateSources.map { InitVarLoader.Source(it.bookId, it.title, it.content) },
        resolve = resolve,
    )
}