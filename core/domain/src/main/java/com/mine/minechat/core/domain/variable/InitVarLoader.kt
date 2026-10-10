package com.mine.minechat.core.domain.variable

import com.mine.minechat.core.model.VariableUpdateStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * MVU `[initvar]` 初始化器：`src/function/initvar/variable_init.ts` 的纯函数移植（M1 无 schema 版）。
 * 对外唯一入口 = [VariableEngine.initialize]。
 *
 * ## 与 MVU 逐条对齐的语义（行号 = variable_init.ts）
 * 1. **无启用书 ⇒ 整体早退**（`initCheck` :126 `if (!is_updated) return`；is_updated 的充要
 *    条件 = 启用书列表非空——`:320` 每本没跳过的书都置 true，与有无 `[initvar]` 条目无关）。
 * 2. **条目匹配 = 标题（MVU 的 comment）含 `[initvar]`，不分大小写；禁用条目照算**（:271）。
 * 3. **条目内容**：剥 `<initvar>...</initvar>` 块壳（没壳就**整条内容**当初始值，:272-277）
 *    → 剥 ```` ``` ````围栏（:278-281）→ **过宏**（:282，由 [resolve] 承担）→ 解析。
 * 4. **书内合并 = correctlyMerge**（:315）：深合并 + **数组整体替换**（[JsonMerge.mergeReplacingArrays]），
 *    后条目赢；条目解析失败 ⇒ **整书弃**（:288-312 的 throw 被 :321 吞掉），账本照记，后面的书继续。
 * 5. **跨书合并 = 浅 spread 且已有优先**（:319 `{...merged_data, ...mvu_data.stat_data}`）：
 *    先扫的书顶层键赢。MVU 扫描序 = **全局书在前、角色书在后**（:232-240）⇒ 全局书顶层赢。
 * 6. **开场白 `<initvar>` 块**（:155-186）：matchAll 逐块解析（开场白文本已在调用方过宏），
 *    ≥1 块成功 ⇒ `stat_data` 整体替换为块合并结果，且**全局书在替换结果之下再合并一次**
 *    （MVU 重置账本只留 primary 后重跑 `loadInitVarData`：私有书跳过、全局书重垫底）；块全失败
 *    ⇒ 不覆盖。
 * 7. **开场白 `<UpdateVariable>` 再跑一遍**（:191 `updateVariables(swipe, current_data)`）。
 * 8. **账本** = `initialized_lorebooks`（MVU 记书名；本端记**书 id**，值同 MVU 是空数组）。
 *
 * ## M1 简化（记方案 §5.9）
 * - 只初始化**选中的那条开场白版本行**（MVU 给 message 0 的每个 swipe 各建一份）；
 * - 无 `$meta`/schema 处理（D12）；
 * - 结果平凡（`{}` 且开场白无更新块）且无任何失败 ⇒ 不写行（MVU 会写一份空记录，纯噪声）；
 * - 有来源但**全军覆没** ⇒ 写 `ParseError` + 空数据行（失败必须可见，D11）。
 */
internal object InitVarLoader {

    private const val MARKER = "[initvar]"

    /** MVU :274 —— 条目内容的块壳（没壳 ⇒ 整条内容即初始值）。 */
    private val ENTRY_BLOCK = Regex(""".*<initvar>.*\n([\s\S]*)\n.*</initvar>.*""")

    /** MVU :278 —— ``` 围栏壳。 */
    private val FENCE = Regex("""```.*\n([\s\S]*)\n```""")

    /** MVU :156 —— 开场白级块（tag 行可带 ``` 开头、闭 tag 前可带 ``` 收尾）。 */
    private val GREETING_BLOCK =
        Regex("""<(initvar)>(?:\s*```.*)?([\s\S]*?)(?:```\s*)?</\1>""", RegexOption.IGNORE_CASE)

    /** 一份初始值来源 = 一条世界书条目（[content] 为原文，宏未过——[resolve] 在剥壳之后才跑）。 */
    data class Source(val bookId: String, val title: String, val content: String)

    /** [globalSources]/[privateSources] 的传入序即扫描序（全局在前 = MVU :232-240 的次序）。 */
    fun load(
        greetingText: String,
        globalSources: List<Source>,
        privateSources: List<Source>,
        resolve: (String) -> String,
    ): VariableEngine.InitResult? {
        if (globalSources.isEmpty() && privateSources.isEmpty()) return null
        var hadFailure = false

        // 每本书各自合并（语义 3/4：书内深合并+数组替换，条目失败整书弃但记账）
        val bookOrder = mutableListOf<String>()
        val bookData = mutableMapOf<String, JsonObject>()
        for ((bookId, entries) in (globalSources + privateSources).groupBy { it.bookId }) {
            bookOrder += bookId
            var merged = JsonObject(emptyMap())
            var failed = false
            for (entry in entries) {
                if (!entry.title.lowercase().contains(MARKER)) continue
                val parsed = StructuredData.parseStringOrNull(resolve(extractEntryContent(entry.content)))
                if (parsed !is JsonObject) {
                    failed = true
                    break
                }
                merged = JsonMerge.mergeReplacingArrays(merged, parsed)
            }
            if (failed) hadFailure = true else bookData[bookId] = merged
        }

        // 跨书：浅合并、已有优先（语义 5）
        var stat = JsonObject(emptyMap())
        for (bookId in bookOrder) {
            bookData[bookId]?.let { stat = shallowUnder(stat, it) }
        }

        // 开场白级块（语义 6）：≥1 块成功 ⇒ 整体替换 + 全局书重新垫底（私有书跳过）
        var overridden: JsonObject? = null
        var anyApplied = false
        for (match in GREETING_BLOCK.findAll(greetingText)) {
            val parsed = StructuredData.parseStringOrNull(match.groupValues[2])
            if (parsed is JsonObject) {
                overridden = JsonMerge.mergeReplacingArrays(overridden ?: JsonObject(emptyMap()), parsed)
                anyApplied = true
            } else {
                hadFailure = true
            }
        }
        if (anyApplied) {
            var replaced = overridden ?: JsonObject(emptyMap())
            for (bookId in globalSources.map { it.bookId }.distinct()) {
                bookData[bookId]?.let { replaced = shallowUnder(replaced, it) }
            }
            stat = replaced
        }

        // 开场白 <UpdateVariable> 再跑一遍（语义 7）
        val base = stat.toString()
        val engine = VariableEngine.apply(base, greetingText)
        val statData = engine.statData ?: base
        val status =
            if (engine.status == VariableUpdateStatus.NoCommands) VariableUpdateStatus.Initialized else engine.status

        // 平凡裁剪（M1 简化）：无数据、无更新 ⇒ 不写行；有失败 ⇒ ParseError 行保可见
        if (statData == "{}" && engine.rawUpdate.isEmpty()) {
            return if (hadFailure) {
                VariableEngine.InitResult("", VariableUpdateStatus.ParseError, ledger(bookOrder), "")
            } else {
                null
            }
        }
        return VariableEngine.InitResult(statData, status, ledger(bookOrder), engine.rawUpdate.ifEmpty { null })
    }

    /** `{...under, ...existing}`：已有的顶层键赢（JS spread 右覆盖左 ⇒ existing 放右边）。 */
    private fun shallowUnder(existing: JsonObject, under: JsonObject): JsonObject {
        val result = LinkedHashMap(under)
        for ((key, value) in existing) result[key] = value
        return JsonObject(result)
    }

    /** 账本序列化：MVU 形状 `{书: []}`，键用本端的书 id。 */
    private fun ledger(bookIds: List<String>): String =
        JsonObject(bookIds.associateWith { JsonArray(emptyList()) }).toString()

    /** MVU :272-281：剥块壳（可选）→ 剥围栏（可选）；都没匹配 ⇒ 整条内容原样。 */
    private fun extractEntryContent(content: String): String {
        var text = content.trim()
        ENTRY_BLOCK.find(text)?.let { text = it.groupValues[1] }
        FENCE.find(text)?.let { text = it.groupValues[1] }
        return text
    }
}