package com.mine.minechat.core.domain.prompt.macro

import com.mine.minechat.core.domain.prompt.macro.engine.DynamicMacroStringValue
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEngine
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEnvBuilder
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEnvCharacter
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEnvMessage
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEnvRawContext
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEnvSettings
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.minechat.core.domain.prompt.macro.engine.MacroVariableStores
import com.mine.minechat.core.domain.prompt.macro.engine.MapVariableStore
import com.mine.minechat.core.domain.prompt.macro.engine.definitions.registerBuiltinMacros
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.random.Random

/**
 * 宏门面 —— **阶段 6 已换芯**（2026-09-15）：内部委托新引擎 [MacroEngine]
 * （ST Macros 2.0 纯 Kotlin 移植，`engine/` 子包），单次 evaluate（§4 条 1，R-1：
 * 6 遍循环退役，嵌套/延迟求值由引擎 Walker 原生处理）。
 *
 * 契约不变：[apply] / [feedChat] / [findUnresolved] / [outlets] 签名与旧版一致，
 * 三触点（PromptBuilder / PipelineWorldInfo / ChatGreetingSeeder）零改动。
 *
 * **有状态**：变量仓库（varLocal/varGlobal）/聊天历史/[outlets] 跨 [apply] 保留——
 * 同一组装流程必须共享同一实例（「最终宏替换·跨消息共享变量表」）。
 *
 * [apply] 的 `doTrim` 参数**已退役**（仅保签名兼容）：新引擎 `{{trim}}` 由 POST
 * legacy-trim 处理器统一吞掉标记及紧邻换行（ST MacroEngine.js:313-316），无 doTrim
 * 分支、无 `\n{3,}` 折叠、无周围空白清理（R-6）。
 *
 * 时间与随机源可注入以便单测：[nowProvider] 默认东八区当前时刻；[random] 供
 * `{{random}}/{{roll}}/{{pick}}`（pick 另按内容哈希+全局偏移确定性播种，R-12）。
 *
 * **旧引擎死代码候命簇**（2026-09-15 用户裁决：生产连接点全部移除、文件不删不动）：
 * [evaluator]/[pass]/[lastOf]/[localVars]/[globalVars] 及 TRIM_MARK 保留原样——
 * 生产路径（[apply]）不可达、零引用；仅为 MacroEvaluator.kt / Strftime.kt 原样可编译
 * + 未来回退能力而存在，删除待用户阶段 7 明令。
 */
class TavernMacroResolver(
    val context: MacroContext = MacroContext(),
    internal val nowProvider: () -> ZonedDateTime = { ZonedDateTime.now(CST) },
    internal val random: Random = Random.Default,
) {

    /** 输出口表（`{{outlet::名}}` 取值），组装分桶后由管线写入。 */
    val outlets = mutableMapOf<String, String>()

    /** 聊天历史（`{{lastMessage}}` 系；[buildEnv] 映射为引擎消息形状）。 */
    internal var chat: List<MacroChatMessage> = emptyList()

    // ===== 新引擎芯 =====

    /** 局部变量仓库（ST ctx.variables.local；跨 apply 持久）。 */
    private val varLocal = MapVariableStore()

    /** 全局变量仓库（ST ctx.variables.global；跨 apply 持久）。 */
    private val varGlobal = MapVariableStore()

    private val registry = MacroRegistry().also {
        registerBuiltinMacros(it, random)
    }
    private val engine = MacroEngine(registry)

    // ===== 旧引擎死代码候命簇（见类 KDoc；生产零引用）=====

    /** 旧局部变量表（死代码候命：MacroEvaluator 编译面，生产路径不再读写）。 */
    internal val localVars = mutableMapOf<String, String>()

    /** 旧全局变量表（死代码候命：同上）。 */
    internal val globalVars = mutableMapOf<String, String>()

    private val evaluator = MacroEvaluator(this)

    /** 喂入聊天历史（`{{lastMessage}}` 系）；null 视为清空。 */
    fun feedChat(messages: List<MacroChatMessage>?) {
        chat = messages?.toList() ?: emptyList()
    }

    /**
     * 全文宏替换：null/空串原样返回，否则构建 env 后**单次** [MacroEngine.evaluate]
     * （PRE 处理器接管 legacy-markers/legacy-time-syntax，POST 接管 unescape-braces/
     * legacy-trim/cleanup-else-marker——旧门面的前置替换与 trim 清理逻辑均已退役）。
     * `doTrim` 已退役（见类 KDoc，R-6）。
     */
    @Suppress("UNUSED_PARAMETER") // doTrim 退役保签名（触点/golden 命名参数调用不破）
    fun apply(text: String?, doTrim: Boolean = true): String? {
        val source = text ?: return text
        if (source.isEmpty()) return source
        return engine.evaluate(source, buildEnv(source))
    }

    /** 文本中仍未解析的宏名称列表，含重复、按出现序（对照 find_unresolved；语义不变）。 */
    fun findUnresolved(text: String?): List<String> {
        if (text.isNullOrEmpty()) return emptyList()
        return MACRO_RE.findAll(text)
            .map { it.groupValues[1].substringBefore("::").trim() }
            .toList()
    }

    /** 新引擎变量仓库快照（golden sequence 变量表断言用；值域 String|Double|List）。 */
    internal fun snapshotVarLocal(): Map<String, Any?> = varLocal.snapshot()
    internal fun snapshotVarGlobal(): Map<String, Any?> = varGlobal.snapshot()

    /** 门面 → 引擎环境映射（MacroEnvRawContext = 阶段 6 注入面，§4.2/§4.3 扩字段全接线）。 */
    private fun buildEnv(source: String) = MacroEnvBuilder.buildFromRawEnv(
        MacroEnvRawContext(
            content = source,
            name1 = context.user,
            name2 = context.char,
            groupOverride = context.group.takeIf { it.isNotEmpty() },
            model = context.model,
            character = MacroEnvCharacter(
                description = context.description,
                personality = context.personality,
                scenario = context.scenario,
                persona = context.persona,
                charPrompt = context.charPrompt,
                charInstruction = context.charInstruction,
                mesExamplesRaw = context.mesExamplesRaw,
                charDepthPrompt = context.charDepthPrompt,
                creatorNotes = context.creatorNotes,
                version = context.charVersion,
                firstMessage = context.firstMessage,
                alternateGreetings = context.alternateGreetings,
            ),
            // {{input}}：env 无 input 字段（§10.6 引擎桩 ''）→ 动态宏覆盖注入（ST 一等机制；
            // 优先级实证 = relational dynamicMacroOverridesRegisteredMacroOfSameName）
            // 记忆六宏（MineChat 原生扩展）：池子在 assemble() 的 suspend 侧算好，此处纯透传。
            dynamicMacros = buildMap {
                put("input", DynamicMacroStringValue(context.input))
                val pools = context.memoryPools
                put("memory_session", DynamicMacroStringValue(pools.session))
                put("memory_assistant", DynamicMacroStringValue(pools.assistant))
                put("memory_global", DynamicMacroStringValue(pools.global))
                put("profile_session", DynamicMacroStringValue(pools.profileSession))
                put("profile_assistant", DynamicMacroStringValue(pools.profileAssistant))
                put("profile_global", DynamicMacroStringValue(pools.profileGlobal))
            },
            original = context.original,
            variables = MacroVariableStores(varLocal, varGlobal),
            messages = chat.map { m ->
                MacroEnvMessage(
                    mes = m.content,
                    isUser = m.role == "user",
                    isSystem = m.role == "system",
                    swipes = m.swipes.ifEmpty { null },
                    // JS 存在性配对：无 swipes 且 swipeId=0 ≡ 属性缺席（currentSwipeId → ''）
                    swipeId = m.swipeId.takeIf { m.swipes.isNotEmpty() || it != 0 },
                    sendDate = m.sendDate,
                )
            },
            chatId = context.chatId,
            maxContext = context.maxContext,
            maxResponse = context.maxResponse,
            outlets = outlets,
            settings = MacroEnvSettings(
                instructEnabled = context.instructEnabled,
                instruct = context.instruct,
                exampleSeparator = context.exampleSeparator,
                chatStart = context.chatStart,
            ),
            lastGenerationType = context.lastGenerationType,
            nowMillis = nowProvider().toInstant().toEpochMilli(),
        ),
    )

    // ===== 以下为旧路径遗存（死代码候命；仅 MacroEvaluator 回调，生产不可达）=====

    /** 旧单遍扫描（死代码候命：MacroEvaluator.eval 嵌套宏体回调）。 */
    internal fun pass(text: String): String {
        val sb = StringBuilder()
        var last = 0
        for (m in MACRO_RE.findAll(text)) {
            sb.append(text, last, m.range.first)
            sb.append(evaluator.eval(m.groupValues[1]))
            last = m.range.last + 1
        }
        sb.append(text, last, text.length)
        return sb.toString()
    }

    /** 旧「最后一条指定角色消息」（死代码候命：MacroEvaluator 回调）。 */
    internal fun lastOf(role: String): String {
        for (m in chat.asReversed()) if (m.role == role) return m.content
        return ""
    }

    internal companion object {
        /** Python `CST = timezone(timedelta(hours=8))`（nowProvider 默认时区，仍活）。 */
        val CST: ZoneOffset = ZoneOffset.ofHours(8)

        /** `'\x00TRIM\x00'` NUL 哨兵（死代码候命：MacroEvaluator 引用）。 */
        val TRIM_MARK = 0.toChar() + "TRIM" + 0.toChar()

        /** 允许一层嵌套的宏体（[findUnresolved] 仍活用；旧 pass 共用）。 */
        val MACRO_RE = Regex("""\{\{((?:[^{}]|\{\{[^{}]*?\}\})*?)\}\}""", RegexOption.DOT_MATCHES_ALL)
    }
}
