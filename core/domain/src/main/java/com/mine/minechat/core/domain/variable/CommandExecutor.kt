package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * 命令执行器（MVU `updateVariables` 主循环 `update_variables.ts:919-1631`）。
 * 本文件放**主循环 + `_.set`/`_.add`**；集合两族见 `CollectionCommands.kt`，共享机制见 `VariableValueOps.kt`。
 *
 * ## 三条骨架事实（都改变结果，逐条有行号）
 * 1. **失败 = 跳过这一条并继续，不是整批回滚**（错误出口 `outError` + `continue`，`:869-880`、
 *    以及 937/1047/1324/… 共 20 处）。⇒ [Batch] 用「成功条数 + 逐条拒绝原因」表达结局，
 *    由 [VariableEngine] 折算成 `Ok`/`Partial`/`ParseError`。
 * 2. **别名在执行前折叠**（`:888-896`）：`remove`/`unset` → `delete`、`assign` → `insert`。
 *    所以真实行为只有 4 种：set / insert / delete / add（外加 move 的空操作）。
 * 3. **路径预处理只作用于第 0 参**（`:824-831`）：先 `trimQuotesAndBackslashes` 再 `pathFix`；
 *    带 [JsonPatchDialect.REASON] 标记的命令**跳过**（它的段已按 JSON Pointer 编码好，
 *    再跑 pathFix 会把段内合法的点号/方括号拆坏）。
 *
 * ## 与 MVU 的有意差异（方案 §5.9 / D10，必须知情）
 * - **数值强转失败 ⇒ 拒绝**：MVU 的 `Number('abc')` 得到 `NaN`，序列化时变成 `null`（静默把数字位
 *   写成 null）。本端拒这条命令并给可读原因，宁可不写。
 * - **日期增量 ⇒ 拒绝**：MVU 对日期串做 ISO 加减（`:1536-1574`），M1 不实现日期类型，一律拒绝。
 * - **schema 三道门（`extensible`/`required`/父路径，`:1050-1105`、`:1368-1397`）⇒ M1 跳过**：
 *   它们全部依赖 M1 尚未落地的 `schema`（D12）。跳过带来的唯一放宽是「顶层新键可 insert」，
 *   而结构污染仍被挡住（目标必须是数组/对象/null，`:1035-1048` 那道门保留）。
 */
internal object CommandExecutor {

    /** [rejections] 只用于诊断留痕；[applied] == 0 且 [rejections] 非空即「一片都没成」。 */
    data class Batch(val document: JsonElement, val applied: Int, val rejections: List<String>)

    fun execute(document: JsonElement, commands: List<VariableCommand>, strictSet: Boolean = false): Batch {
        var current = document
        var applied = 0
        val rejections = mutableListOf<String>()

        for (command in commands) {
            val segments = resolveSegments(command)
            val outcome = when (command.type) {
                VariableCommandType.Set -> set(current, segments, command, strictSet)
                // `assign` 与 `insert` 同族（别名折叠，`:888-896`）
                VariableCommandType.Insert, VariableCommandType.Assign -> executeInsert(current, segments, command)
                // `remove`/`unset` 与 `delete` 同族
                VariableCommandType.Remove, VariableCommandType.Unset, VariableCommandType.Delete ->
                    executeDelete(current, segments, command)

                VariableCommandType.Add -> add(current, segments, command)
                // MVU 主 switch 里**根本没有 move 分支**（`:928-1631`，也无 default）⇒ 静默空操作：
                // 不报错、不改数据、不写 display。忠实照搬（记于方案 §5.9）。
                VariableCommandType.Move -> CommandOutcome.Applied(current)
            }
            when (outcome) {
                is CommandOutcome.Applied -> {
                    current = outcome.document
                    applied++
                }

                is CommandOutcome.Rejected -> rejections += outcome.reason
            }
        }

        return Batch(current, applied, rejections)
    }

    private fun resolveSegments(command: VariableCommand): List<String> {
        val raw = command.args.firstOrNull().orEmpty()
        if (command.reason == JsonPatchDialect.REASON) return LodashPath.segments(raw)
        return LodashPath.segments(PathFix.fix(ValueEvaluator.stripQuotesAndBackslashes(raw)))
    }

    // ===== _.set（:931-1020）=====

    private fun set(
        document: JsonElement,
        segments: List<String>,
        command: VariableCommand,
        strictSet: Boolean,
    ): CommandOutcome {
        val atRoot = segments.isEmpty()
        if (!atRoot && !JsonPath.contains(document, segments)) {
            // :933-938 —— 「路径必须已存在」，**不建层**（MVU 用它挡住结构污染）
            return CommandOutcome.Rejected("set: 路径不存在 `${segments.joinToString(".")}`（不自动建层）")
        }

        val newValue = when (val parsed = parseCommandValue(command.args.last())) {
            is ParsedValue.Ok -> parsed.value
            is ParsedValue.Bad -> return CommandOutcome.Rejected("set: ${parsed.reason}")
        }

        val oldValue = if (atRoot) document else JsonPath.get(document, segments)

        // VWD 支（:954-970）：只改 [0]、保留 [1] 描述。第 4 个条件（[0] 不是数组）是 MVU 明写的。
        val vwd = if (strictSet) null else JsonCollections.asValueWithDescription(oldValue)
        if (vwd != null && vwd[0] !is JsonArray) {
            val head = vwd[0]
            val replacement = if (JsonCollections.numberValue(head) != null && newValue !is JsonNull) {
                coerceToNumber(newValue) ?: return numberCoercionRejected("set", command.args.last())
            } else {
                newValue
            }
            return writeAt(document, segments, JsonArray(listOf(replacement, vwd[1])))
        }

        // 数字强转支（:971-976）：旧值是数字、新值非 null 且是**字符串** ⇒ Number(newValue)
        val oldIsNumber = oldValue?.let { JsonCollections.numberValue(it) } != null
        val newIsString = (newValue as? JsonPrimitive)?.isString == true
        val effective = if (oldIsNumber && newValue !is JsonNull && newIsString) {
            coerceToNumber(newValue) ?: return numberCoercionRejected("set", command.args.last())
        } else {
            newValue
        }

        return writeAt(document, segments, effective)
    }

    // ===== _.add（:1495-1630）=====

    private fun add(document: JsonElement, segments: List<String>, command: VariableCommand): CommandOutcome {
        if (command.args.size != 2) return CommandOutcome.Rejected("add: 只接受恰好 2 个参数")
        if (segments.isEmpty() || !JsonPath.contains(document, segments)) {
            return CommandOutcome.Rejected("add: 路径不存在（add 不建层）")
        }

        val old = JsonPath.get(document, segments)
        val vwd = JsonCollections.asAddableValueWithDescription(old)
        val target = vwd?.get(0) ?: old ?: JsonNull

        val delta = when (val parsed = parseCommandValue(command.args[1])) {
            is ParsedValue.Ok -> parsed.value
            is ParsedValue.Bad -> return CommandOutcome.Rejected("add: ${parsed.reason}")
        }
        // MVU：增量必须是 number（引号包着的 `'5'` 解析成字符串 ⇒ 报 deltaNotNumber）。
        // **没有布尔取反、没有字符串拼接**（源码里 toggle 测试整段被注释掉）。
        val deltaNumber = JsonCollections.numberValue(delta)
            ?: return CommandOutcome.Rejected("add: 增量必须是数字（本端无字符串拼接/布尔取反）")

        val current = JsonCollections.numberValue(target)
            ?: return if ((target as? JsonPrimitive)?.isString == true) {
                CommandOutcome.Rejected(
                    "add: 目标是字符串且增量是数字 —— MVU 会按日期串做 ISO 加减，M1 不支持（拒绝以免静默错值）"
                )
            } else {
                CommandOutcome.Rejected("add: 目标不是数字（不支持布尔/对象/数组/字符串拼接）")
            }

        val updated = ValueEvaluator.jsonNumber(Arithmetic.converge(current + deltaNumber))
        // VWD 只改 [0]、保留 [1]；且 add **不检查 strictSet**（与 set 不同，:1510-1516）
        val result = if (vwd != null) JsonArray(listOf(updated, vwd[1])) else updated
        return writeAt(document, segments, result)
    }

    private fun numberCoercionRejected(verb: String, argument: String) = CommandOutcome.Rejected(
        "$verb: 数字位的新值 `$argument` 无法转成数字（MVU 会写入 NaN → 序列化成 null；本端拒绝以免静默变 null）"
    )
}