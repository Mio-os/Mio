package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * JSONPatch 方言 → 命令（MVU `extractJsonPatch` `update_variables.ts:370-427`
 * + `jsonPatchPathToCommandPath` `:361-368` + `pathSegmentsToLodashPath` `:355-359`）。
 *
 * ## op 映射表（区分大小写，只有这 6 个；其余**静默丢弃**）
 * | op | 命令 | 参数 |
 * |---|---|---|
 * | `replace` | [VariableCommandType.Set] | `[完整路径, JSON.stringify(value)]` |
 * | `delta` | [VariableCommandType.Add] | `[完整路径, JSON.stringify(value)]` |
 * | `insert` / `add` | [VariableCommandType.Insert] | `[容器路径, 末段, JSON.stringify(value)]` |
 * | `remove` | [VariableCommandType.Delete] | `[完整路径]` |
 * | `move` | [VariableCommandType.Move] | `[from, to]` —— ⚠ 执行层**没有 move 分支**，实际是静默空操作 |
 * | 其他（含 `copy`/`test`） | — | 丢弃 |
 *
 * ## 路径为什么要编成 `["段"]` 而不是直接留 JSON Pointer
 * 点号与方括号在键名里是**合法字符**（`主角.备注`、`a[b]`），而 lodash 路径把它们当分隔符。
 * 所以这里按 JSON Pointer 的原始分段**逐段转义**成方括号形式，并打上 [REASON] 标记 —— 执行层的
 * 路径预处理会**跳过**带该标记的命令（MVU `:824-831`），否则 `pathFix` 会把转义好的段拆坏。
 */
internal object JsonPatchDialect {

    /** 来源标记：同时是「跳过 pathFix」的开关（MVU 用同一个 `reason` 字段干这两件事）。 */
    const val REASON = "json_patch"

    private val DIGITS = Regex("""^\d+$""")

    /**
     * @param patchText 补丁块**内容**（已由 [VariableMarkup] 切好）
     * @param sourceIndex 补丁块内容在原文里的起点（回填 [VariableCommand.sourceIndex]）
     * @return 命令列表；**不是合法补丁或解析失败 → 空列表**（MVU `:456-471`：不报错、不进 errors，
     *   但块文本已被遮蔽，所以里面的脚本式字符串不会被重复执行）
     */
    fun toCommands(patchText: String, sourceIndex: Int): List<VariableCommand> {
        val root = StructuredData.parseFencedOrNull(patchText) as? JsonArray ?: return emptyList()
        val commands = mutableListOf<VariableCommand>()

        for (element in root) {
            // isJsonPatch（util.ts:48-62）：每项必须是对象、op 是 string、
            // 且 path 是 string（或 op === 'move' 且 to 是 string）；任一项不合 ⇒ **整份补丁作废**。
            val op = element as? JsonObject ?: return emptyList()
            val name = stringOf(op["op"]) ?: return emptyList()
            val pointer = stringOf(op["path"]) ?: if (name == "move") stringOf(op["to"]) ?: return emptyList() else return emptyList()

            val mapped = mapOperation(name, pointer, op, sourceIndex) ?: continue
            commands += mapped
        }

        return commands
    }

    private fun mapOperation(
        name: String,
        pointer: String,
        op: JsonObject,
        sourceIndex: Int,
    ): VariableCommand? {
        val path = pointerToCommandPath(pointer)
        return when (name) {
            "replace" -> command(VariableCommandType.Set, listOf(path, argumentOf(op["value"])), sourceIndex)
            "delta" -> command(VariableCommandType.Add, listOf(path, argumentOf(op["value"])), sourceIndex)

            "insert", "add" -> {
                val segments = decodePointer(pointer)
                val last = segments.lastOrNull() ?: ""
                command(
                    type = VariableCommandType.Insert,
                    args = listOf(
                        segmentsToLodashPath(segments.dropLast(1)),
                        // 末段是纯数字 ⇒ **裸数字**入参（parseCommandValue 会得到 number ⇒ 走 splice 插入）；
                        // 否则 JSON 字符串化（`-` 变成 `"-"`，执行层解释为「追加到尾部」）。
                        if (DIGITS.matches(last)) last else argumentOf(JsonPrimitive(last)),
                        argumentOf(op["value"]),
                    ),
                    sourceIndex = sourceIndex,
                )
            }

            "remove" -> command(VariableCommandType.Delete, listOf(path), sourceIndex)

            "move" -> command(
                type = VariableCommandType.Move,
                args = listOf(
                    pointerToCommandPath(stringOf(op["from"]).orEmpty()),
                    pointerToCommandPath(stringOf(op["to"]).orEmpty()),
                ),
                sourceIndex = sourceIndex,
            )

            else -> null // copy / test 等：MVU 无 default 分支 ⇒ 静默丢弃
        }
    }

    /** JSON Pointer → 命令路径（`:361-368`）：去前导 `/` → 切段 → `~1`→`/`、`~0`→`~` → 编成方括号串。 */
    fun pointerToCommandPath(pointer: String): String = segmentsToLodashPath(decodePointer(pointer))

    /** 空指针与无前导斜杠的写法都接受（`json_patch_suite.ts:180-212`）。 */
    private fun decodePointer(pointer: String): List<String> {
        val body = pointer.removePrefix("/")
        if (body.isEmpty()) return emptyList()
        // 顺序符合 RFC 6901：先 ~1 后 ~0，否则 `~01` 会被错误还原成 `/`
        return body.split("/").map { it.replace("~1", "/").replace("~0", "~") }
    }

    /** `pathSegmentsToLodashPath`（`:355-359`）：每段 `["段"]`，段内 `\`→`\\`、`"`→`\"`。 */
    private fun segmentsToLodashPath(segments: List<String>): String = segments.joinToString("") { segment ->
        "[\"" + segment.replace("\\", "\\\\").replace("\"", "\\\"") + "\"]"
    }

    /** MVU 一律把值 `JSON.stringify` 成**参数串**，再交给执行期的 `parseCommandValue` 解析回来（类型保真）。 */
    private fun argumentOf(value: JsonElement?): String =
        Json.encodeToString(JsonElement.serializer(), value ?: JsonNull)

    private fun command(type: VariableCommandType, args: List<String>, sourceIndex: Int) = VariableCommand(
        type = type,
        fullMatch = "",
        args = args,
        reason = REASON,
        sourceIndex = sourceIndex,
    )

    private fun stringOf(element: JsonElement?): String? =
        (element as? JsonPrimitive)?.takeIf { it.isString }?.content
}