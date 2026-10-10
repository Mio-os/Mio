package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.core.domain.repository.MessageVariableRepository
import com.mine.minechat.core.domain.variable.VariableEngine
import com.mine.minechat.core.model.MessageVariable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 桥会话上下文：激活请求携带的面板归属消息（写目标钉死、继承链根）。 */
internal data class RichBridgeContext(
    val messageId: String,
)

/**
 * **MVU 变量命令集**（台账 T12）——JSR iframe 变量 API 族（`D:\Mine\JS-Slash-Runner\src\function\variables.ts`
 * 对拍）六命令的 MineChat 落地，注册进 [RichBridgeDispatcher]（桥公用裁定的第一批消费者）。
 *
 * ## 与 JSR 的对拍表（差异全记方案 §3.6 / §6 T12）
 * - `getVariables / getAllVariables`：message 域读——默认/`latest` = `nearestWithData`（**含自身
 *   向上的 D5 继承链** = 面板的真实视图，非酒馆的「平面最后一条」）；显式 `message_id` = 精确取。
 *   `getAllVariables` 的多域级联合并在本端退化为单一 message 链（其余域无存储，见下）。
 * - `replaceVariables / insertOrAssignVariables / insertVariables / deleteVariable`：写**不走裸树改**，
 *   而是合成 MVU 命令块喂 [VariableEngine.apply]（core:domain 公开唯一入口）⇒ MVU 不变量、拒绝
 *   留痕、逐楼重演全部保真；`replace` 落 `_.set('', v)` 根替换（引擎写回即整份）。
 * - **写目标钉死面板所属消息**（[RichBridgeContext.messageId]，防串楼层）；显式 `message_id`
 *   与之不符 ⇒ [WRITE_PINNED] 拒绝。`rawUpdate` 以追加方式保留（自身原块 + 桥合成块 ⇒ 重演可复现）。
 * - `updateVariablesWith(fn)`：函数参数不可序列化 ⇒ **不提供**（面板 get→改→replace 等价）。
 * - 作用域：JSR 默认 `chat`；本端仅 `message` 有持久面，其余域（chat/global/character/preset/
 *   script/extension）⇒ [SCOPE_UNSUPPORTED] 明确报错不装哑。
 */
internal class MvuBridgeCommands(
    private val repo: MessageVariableRepository,
    private val context: () -> RichBridgeContext?,
) {

    fun registerInto(dispatcher: RichBridgeDispatcher) {
        dispatcher.register("getVariables") { args -> getVariables(args) }
        dispatcher.register("getAllVariables") { args -> getAllVariables(args) }
        dispatcher.register("replaceVariables") { args -> replaceVariables(args) }
        dispatcher.register("insertOrAssignVariables") { args -> insertOrAssignVariables(args) }
        dispatcher.register("insertVariables") { args -> insertVariables(args) }
        dispatcher.register("deleteVariable") { args -> deleteVariable(args) }
    }

    // ===== 读 =====

    private suspend fun getVariables(args: JsonObject): JsonElement =
        readTree(readTargetStat(args))

    private suspend fun getAllVariables(args: JsonObject): JsonElement {
        // JSR = global+character+chat+消息链级联合并；本端唯一域 = message 链 ⇒ 退化为同链继承视图
        val ctx = requireContext()
        return readTree(repo.nearestWithData(ctx.messageId)?.statData)
    }

    /** 读目标裁定：缺省/`latest` ⇒ 继承链（含自身）；显式串 id ⇒ 精确；数字楼层 ⇒ 本端无此坐标系。 */
    private suspend fun readTargetStat(args: JsonObject): String? {
        val ctx = requireContext()
        requireMessageScope(args)
        val id = args["message_id"] as? JsonPrimitive ?: return repo.nearestWithData(ctx.messageId)?.statData
        if (!id.isString) {
            throw RichBridgeException(
                RichBridgeProtocol.ErrorCode.BAD_ARGS,
                "message_id 须为 MineChat 消息 id（字符串）或 \"latest\"；本端无数字楼层坐标系（JSR 数字楼层不适用）",
            )
        }
        return when (id.content) {
            "latest" -> repo.nearestWithData(ctx.messageId)?.statData
            else -> repo.ofMessage(id.content)?.statData
        }
    }

    // ===== 写（合成 MVU 命令块 → VariableEngine.apply → upsert 面板所属行）=====

    private suspend fun replaceVariables(args: JsonObject): JsonElement {
        val ctx = requireContext()
        requireMessageScope(args)
        requireWriteTarget(args, ctx)
        val vars = requireVariables(args)
        return applySynth(ctx, baseRow(ctx), listOf("_.set('', ${vars.toString()});"))
    }

    private suspend fun insertOrAssignVariables(args: JsonObject): JsonElement {
        val ctx = requireContext()
        requireMessageScope(args)
        requireWriteTarget(args, ctx)
        val leaves = BridgeJsonOps.flattenForMerge(requireVariables(args))
        val base = baseRow(ctx)
        return applySynth(ctx, base, leafCommands(readTree(base?.statData), leaves))
    }

    private suspend fun insertVariables(args: JsonObject): JsonElement {
        val ctx = requireContext()
        requireMessageScope(args)
        requireWriteTarget(args, ctx)
        val base = baseRow(ctx)
        val current = readTree(base?.statData)
        // JSR insertVariables = mergeWith({}, new, old)：旧值胜 ⇒ 只写「当前不存在」的叶子
        val absent = BridgeJsonOps.flattenForMerge(requireVariables(args))
            .filter { (segments, _) -> !BridgeJsonOps.contains(current, segments) }
        return applySynth(ctx, base, leafCommands(current, absent))
    }

    private suspend fun deleteVariable(args: JsonObject): JsonElement {
        val ctx = requireContext()
        requireMessageScope(args)
        requireWriteTarget(args, ctx)
        val path = (args["variable_path"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw RichBridgeException(RichBridgeProtocol.ErrorCode.BAD_ARGS, "variable_path 缺失或非字符串")
        val segments = BridgeJsonOps.parsePath(path)
        if (segments.isEmpty()) {
            throw RichBridgeException(RichBridgeProtocol.ErrorCode.BAD_ARGS, "variable_path 解析不出路径段：$path")
        }
        val base = baseRow(ctx)
        val current = readTree(base?.statData)
        if (!BridgeJsonOps.contains(current, segments)) {
            // JSR 对不存在路径 = 无操作返回（delete_occurred:false），不是错误
            return JsonObject(
                mapOf(
                    "variables" to current,
                    "delete_occurred" to JsonPrimitive(false),
                ),
            )
        }
        val tree = applySynth(ctx, base, listOf("_.remove('${BridgeJsonOps.renderPath(segments)}');"))
        return JsonObject(
            mapOf(
                "variables" to tree,
                "delete_occurred" to JsonPrimitive(true),
            ),
        )
    }

    // ===== 共用机制 =====

    private suspend fun baseRow(ctx: RichBridgeContext): MessageVariable? =
        repo.ofMessage(ctx.messageId) ?: repo.nearestWithData(ctx.messageId)

    private suspend fun applySynth(
        ctx: RichBridgeContext,
        base: MessageVariable?,
        commands: List<String>,
    ): JsonElement {
        if (commands.isEmpty()) return readTree(base?.statData) // 空合并 = JSR 无操作语义
        val synth = "<UpdateVariable>\n" + commands.joinToString("\n") + "\n</UpdateVariable>"
        val baseStat = base?.statData?.takeIf { it.isNotEmpty() }
        val result = VariableEngine.apply(baseStat, synth)
        val statData = result.statData
            ?: throw RichBridgeException(
                RichBridgeProtocol.ErrorCode.ENGINE_REJECTED,
                "MVU 引擎拒绝了全部命令：${result.rejections.joinToString("；").ifEmpty { "无原因" }}",
            )
        // 写目标行 = **面板自己的行**（[base] 只是继承底状态——base 是祖先行时绝不能回写祖先，
        // 串楼层即此处；祖先的 rawUpdate/displayData 也不带过来）。own 原块 + 桥合成块 ⇒ 重演可复现。
        val own = base?.takeIf { it.messageId == ctx.messageId }
        repo.upsert(
            (own ?: MessageVariable(messageId = ctx.messageId)).let { row ->
                row.copy(
                    statData = statData,
                    status = result.status,
                    rawUpdate = listOfNotNull(
                        own?.rawUpdate?.takeIf { it.isNotEmpty() },
                        result.rawUpdate,
                    ).joinToString("\n"),
                )
            },
        )
        return readTree(statData)
    }

    private fun setCommand(segments: List<String>, value: JsonElement): String =
        "_.set('${BridgeJsonOps.renderPath(segments)}', ${value.toString()});"

    /**
     * 叶写命令合成（按引擎真口径，非 lodash 直译）：**已存在叶 ⇒ `_.set`**（严格写 + VWD 支——
     * MVU `[值, 条件]` 二元组只改 [0]、保 [1] 描述位，比 JSR 整叶替换更保 MVU 存储格式）；
     * **缺失叶 ⇒ `_.insert(父, 键, 值)`**（建叶；顶层新键即 insert('', k, v)）。**缺失中间层 ⇒
     * 自顶向下先建对象**（insert 系不建层——MVU 结构防污染设计；展平结果只有对象键，无数组索引）。
     * 同一缺失前缀只建一次（去重防二次 insert 把已建容器重置成 `{}`）。
     */
    private fun leafCommands(
        current: JsonElement,
        leaves: List<Pair<List<String>, JsonElement>>,
    ): List<String> {
        val commands = mutableListOf<String>()
        val created = mutableSetOf<List<String>>()
        for ((segments, value) in leaves) {
            for (depth in 1 until segments.size) {
                val prefix = segments.subList(0, depth)
                if (prefix in created || BridgeJsonOps.contains(current, prefix)) continue
                commands += "_.insert('${BridgeJsonOps.renderPath(prefix.dropLast(1))}', ${JsonPrimitive(prefix.last())}, {});"
                created += prefix
            }
            commands += if (BridgeJsonOps.contains(current, segments)) {
                setCommand(segments, value)
            } else {
                "_.insert('${BridgeJsonOps.renderPath(segments.dropLast(1))}', ${JsonPrimitive(segments.last())}, ${value.toString()});"
            }
        }
        return commands
    }

    private suspend fun requireContext(): RichBridgeContext =
        context() ?: throw RichBridgeException(
            RichBridgeProtocol.ErrorCode.NOT_MOUNTED,
            "桥未挂载（快照期为只读投影不挂桥；无会话上下文）",
        )

    private fun requireMessageScope(args: JsonObject) {
        val type = (args["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "chat" // JSR 默认 chat
        if (type != "message") {
            throw RichBridgeException(
                RichBridgeProtocol.ErrorCode.SCOPE_UNSUPPORTED,
                "MineChat 桥仅开放 message 变量域（请求：$type）；chat/global/character 等 ST 域在本端无持久存储，待后续落地后扩",
            )
        }
    }

    /** 写目标钉死：显式 message_id 与面板所属消息不符 ⇒ 拒（'latest'/缺省 = 面板自身，放行）。 */
    private fun requireWriteTarget(args: JsonObject, ctx: RichBridgeContext) {
        val id = (args["message_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return
        if (id != "latest" && id != ctx.messageId) {
            throw RichBridgeException(
                RichBridgeProtocol.ErrorCode.WRITE_PINNED,
                "桥写目标钉死在面板所属消息（$id ≠ ${ctx.messageId}）；跨楼层改写属串楼层风险，D5 裁定拒绝",
            )
        }
    }

    private fun requireVariables(args: JsonObject): JsonObject =
        args["variables"] as? JsonObject
            ?: throw RichBridgeException(RichBridgeProtocol.ErrorCode.BAD_ARGS, "variables 缺失或非对象")

    private fun readTree(statData: String?): JsonElement {
        if (statData.isNullOrBlank()) return JsonObject(emptyMap())
        return runCatching { Json.parseToJsonElement(statData) }.getOrElse {
            throw RichBridgeException(
                RichBridgeProtocol.ErrorCode.INTERNAL,
                "变量快照不是合法 JSON：${it.message ?: "解析失败"}",
            )
        }
    }
}
