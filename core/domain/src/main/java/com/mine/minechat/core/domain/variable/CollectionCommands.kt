package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * `_.insert` / `_.assign`（`update_variables.ts:1022-1288`）与 `_.delete` / `_.remove` / `_.unset`
 * （`:1290-1493`）两条集合分支。共享机制见 [CommandOutcome] / [writeAt] / [parseCommandValue]。
 *
 * ## 两条分支各自的非显然口径
 * - **insert 的参数个数决定语义**：2 参 = 并入集合（数组 push / 对象 `_.merge` 深合并）；
 *   3 参 = 按键写入，而**键是数字还是字符串**又分叉成「插入」与「覆盖」（见 [executeInsert]）。
 * - **delete 有一条不走通用逻辑的快车道**：1 参且路径末段是纯数字时直接对数组 `splice`，
 *   它**不做 schema 校验、也不写 display/delta**（`:1294-1318` 的 `continue`）。M1 无 display
 *   通道，所以只体现为「不经过 contains 检查」——行为上等价，故照搬不走捷径。
 */
internal fun executeInsert(document: JsonElement, segments: List<String>, command: VariableCommand): CommandOutcome {
    val atRoot = segments.isEmpty()
    val exists = atRoot || JsonPath.contains(document, segments)
    val existing = if (atRoot) document else JsonPath.get(document, segments)

    // `:1035-1048` —— 目标必须是数组/对象，或 **null**；`undefined`（路径不存在）也走这道拒绝
    // （JS 里 `_.isObject(undefined) === false`）。
    if (existing != null && existing !is JsonArray && existing !is JsonObject) {
        return CommandOutcome.Rejected("insert: 目标是原语，拒绝以免结构污染")
    }
    if (existing == null && !exists) {
        return CommandOutcome.Rejected("insert: 目标路径不存在（MVU 把 undefined 当原语拒绝，不自动建层）")
    }

    return if (command.args.size >= 3) {
        insertAt(document, segments, existing, command)
    } else {
        insertValue(document, segments, existing, command)
    }
}

/** 2 参 = 并入集合（`:1112-1172`）。 */
private fun insertValue(
    document: JsonElement,
    segments: List<String>,
    existing: JsonElement?,
    command: VariableCommand,
): CommandOutcome {
    val value = when (val parsed = parseCommandValue(command.args[1])) {
        is ParsedValue.Ok -> parsed.value
        is ParsedValue.Bad -> return CommandOutcome.Rejected("insert: ${parsed.reason}")
    }

    return when (existing) {
        // 数组 ⇒ 追加到尾部（MVU 中间还有 template 调和，M1 无 schema ⇒ 无 template）
        is JsonArray -> writeAt(document, segments, JsonArray(existing + value))

        // 对象 + 值是普通对象 ⇒ `_.merge` 深合并；值是数组/标量 ⇒ 拒绝（`:1160-1171`）
        is JsonObject -> if (value is JsonObject) {
            writeAt(document, segments, JsonMerge.merge(existing, value))
        } else {
            CommandOutcome.Rejected("insert: 目标是对象，但并入的值不是对象（MVU 拒绝数组/标量并入对象）")
        }

        // 目标为 null ⇒ 按值类型建容器再走同一套（`:1131-1134`）
        else -> if (value is JsonObject) {
            writeAt(document, segments, JsonMerge.merge(JsonObject(emptyMap()), value))
        } else {
            writeAt(document, segments, JsonArray(listOf(value)))
        }
    }
}

/** 3 参 = 按键/下标写入（`:1173-1251`）。 */
private fun insertAt(
    document: JsonElement,
    segments: List<String>,
    existing: JsonElement?,
    command: VariableCommand,
): CommandOutcome {
    val key = when (val parsed = parseCommandValue(command.args[1])) {
        is ParsedValue.Ok -> parsed.value
        is ParsedValue.Bad -> return CommandOutcome.Rejected("insert: ${parsed.reason}")
    }
    val value = when (val parsed = parseCommandValue(command.args[2])) {
        is ParsedValue.Ok -> parsed.value
        is ParsedValue.Bad -> return CommandOutcome.Rejected("insert: ${parsed.reason}")
    }

    val keyNumber = JsonCollections.numberValue(key)
    val keyIsDash = (key as? JsonPrimitive)?.let { it.isString && it.content == "-" } == true

    return when (existing) {
        is JsonArray -> when {
            // `'-'` ⇒ 追加到尾部（JSON Patch 的数组尾标记，`:1204`）
            keyIsDash -> writeAt(document, segments, JsonArray(existing + value))

            // 裸数字 ⇒ `splice(idx, 0, v)`：**插入**（越界追加、负下标插到倒数第一之前，`:1213`）
            keyNumber != null -> writeAt(document, segments, JsonCollections.spliceInsert(existing, keyNumber.toInt(), value))

            // 字符串键：`typeof keyOrIndex === 'number'` 不成立 ⇒ MVU 走 `collection[String(key)] = v`。
            // 对数组而言，**规范下标的字符串**（`"0"`）是原地覆盖；非规范键（`"00"`/`"1.5"`/`"abc"`）
            // 只是给数组挂了个属性，`JSON.stringify` 时**会被丢掉** ⇒ 本端判失败更诚实。
            else -> {
                val text = jsStringOf(key)
                val index = if (CANONICAL_INDEX.matches(text)) text.toInt() else null
                when {
                    index == null -> CommandOutcome.Rejected(
                        "insert: 数组上的键 `$text` 不是规范下标（JS 里会变成序列化即丢的属性）"
                    )

                    index > MAX_INDEX -> CommandOutcome.Rejected("insert: 下标 $index 过大（JS 会造巨型稀疏数组）")
                    else -> writeAt(document, segments, JsonCollections.setArrayIndex(existing, index, value))
                }
            }
        }

        // 对象 ⇒ 键存在即覆盖、不存在即新建（M1 无 schema ⇒ 不再有 unknownKey 门）
        is JsonObject -> writeAt(document, segments, putKey(existing, jsStringOf(key), value))

        // 目标为 null ⇒ 建对象再写键（`:1229-1250`）
        else -> writeAt(document, segments, putKey(JsonObject(emptyMap()), jsStringOf(key), value))
    }
}

/** `_.delete` / `_.remove` / `_.unset`（`:1290-1493`）。别名已在 [CommandExecutor.execute] 折叠。 */
internal fun executeDelete(document: JsonElement, segments: List<String>, command: VariableCommand): CommandOutcome {
    val last = segments.lastOrNull()

    // 数组元素快车道（仅 1 参且末段是纯数字，`:1294-1318`）：真数组且 `idx < length` 才删。
    if (command.args.size == 1 && last != null && DIGITS.matches(last)) {
        val containerPath = segments.dropLast(1)
        val container = if (containerPath.isEmpty()) document else JsonPath.get(document, containerPath)
        if (container is JsonArray) {
            JsonCollections.spliceRemove(container, last.toInt())?.let { shrunk ->
                return writeAt(document, containerPath, shrunk)
            }
        }
        // 快车道不成立 ⇒ 继续走通用路径（MVU 同样不 return）
    }

    if (segments.isEmpty() || !JsonPath.contains(document, segments)) {
        return CommandOutcome.Rejected("delete: 路径不存在")
    }

    if (command.args.size <= 1) {
        return JsonPath.remove(document, segments)?.let { CommandOutcome.Applied(it) }
            ?: CommandOutcome.Rejected("delete: 路径不存在")
    }

    val container = if (segments.isEmpty()) document else JsonPath.get(document, segments)
    if (container !is JsonArray && container !is JsonObject) {
        return CommandOutcome.Rejected("delete: 2 参删除要求在集合内删元素，目标是原语")
    }

    val target = when (val parsed = parseCommandValue(command.args[1])) {
        is ParsedValue.Ok -> parsed.value
        is ParsedValue.Bad -> return CommandOutcome.Rejected("delete: ${parsed.reason}")
    }

    return when (container) {
        // 数组：第 2 参是数字 ⇒ 下标；否则 ⇒ `_.isEqual` 深度相等找第一个匹配（`:1436-1459`）
        is JsonArray -> {
            val index = JsonCollections.numberValue(target)?.toInt()
                ?: container.indexOfFirst { JsonCollections.jsonEquals(it, target) }.takeIf { it >= 0 }
                ?: return CommandOutcome.Rejected("delete: 数组里没有与目标深度相等的元素")
            JsonCollections.spliceRemove(container, index)?.let { writeAt(document, segments, it) }
                ?: CommandOutcome.Rejected("delete: 下标 $index 越界（越界与负下标一律不删）")
        }

        // 对象：第 2 参是数字 ⇒ 按 Object.keys 顺序删第 n 个键（0 基）；否则按键名
        is JsonObject -> {
            val index = JsonCollections.numberValue(target)?.toInt()
            val key = if (index != null) {
                container.keys.toList().getOrNull(index)
                    ?: return CommandOutcome.Rejected("delete: 对象里没有第 $index 个键")
            } else {
                jsStringOf(target)
            }
            if (!container.containsKey(key)) return CommandOutcome.Rejected("delete: 对象里没有键 `$key`")
            writeAt(document, segments, JsonObject(LinkedHashMap(container).apply { remove(key) }))
        }
    }
}

private val DIGITS = Regex("""^\d+$""")

/** 规范数组下标（JS `String(ToUint32(n)) === s` 的可读子集）：`0` 或非零开头。 */
private val CANONICAL_INDEX = Regex("""^(0|[1-9]\d*)$""")

/** 越界字符串下标的上限：防一条 `_.insert('a', "99999999", v)` 把内存吃掉。 */
private const val MAX_INDEX = 10_000