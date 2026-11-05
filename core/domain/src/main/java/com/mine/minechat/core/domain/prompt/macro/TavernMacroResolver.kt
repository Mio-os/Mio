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

// 宏门面：内部委托 MacroEngine（ST Macros 2.0 纯 Kotlin 移植）单次 evaluate，供 PromptBuilder / PipelineWorldInfo / ChatGreetingSeeder 三触点使用。
// 有状态：变量仓库/聊天历史/outlets 跨 apply 保留，同一组装流程必须共享同一实例。
class TavernMacroResolver(
    val context: MacroContext = MacroContext(),
    internal val nowProvider: () -> ZonedDateTime = { ZonedDateTime.now(CST) },
    internal val random: Random = Random.Default,
) {

    // 输出口表（{{outlet::名}} 取值），组装分桶后由管线写入。
    val outlets = mutableMapOf<String, String>()

    // 聊天历史（{{lastMessage}} 系），buildEnv 映射为引擎消息形状。
    internal var chat: List<MacroChatMessage> = emptyList()

    // 局部变量仓库（ST ctx.variables.local；跨 apply 持久）。
    private val varLocal = MapVariableStore()

    // 全局变量仓库（ST ctx.variables.global；跨 apply 持久）。
    private val varGlobal = MapVariableStore()

    private val registry = MacroRegistry().also {
        registerBuiltinMacros(it, random)
    }
    private val engine = MacroEngine(registry)

    // ===== 旧引擎死代码候命簇（生产零引用，见类注释）=====

    // 旧局部变量表（MacroEvaluator 编译面，生产路径不再读写）。
    internal val localVars = mutableMapOf<String, String>()

    // 旧全局变量表（同上）。
    internal val globalVars = mutableMapOf<String, String>()

    private val evaluator = MacroEvaluator(this)

    // 喂入聊天历史（{{lastMessage}} 系）；null 视为清空。
    fun feedChat(messages: List<MacroChatMessage>?) {
        chat = messages?.toList() ?: emptyList()
    }

    // 全文宏替换：构建 env 后单次 MacroEngine.evaluate；doTrim 已退役仅保签名兼容。
    @Suppress("UNUSED_PARAMETER") // doTrim 退役保签名（触点/golden 命名参数调用不破）
    fun apply(text: String?, doTrim: Boolean = true): String? {
        val source = text ?: return text
        if (source.isEmpty()) return source
        return engine.evaluate(source, buildEnv(source))
    }

    // 文本中仍未解析的宏名称列表，含重复、按出现序。
    fun findUnresolved(text: String?): List<String> {
        if (text.isNullOrEmpty()) return emptyList()
        return MACRO_RE.findAll(text)
            .map { it.groupValues[1].substringBefore("::").trim() }
            .toList()
    }

    // 新引擎变量仓库快照（golden 测试断言用）。
    internal fun snapshotVarLocal(): Map<String, Any?> = varLocal.snapshot()
    internal fun snapshotVarGlobal(): Map<String, Any?> = varGlobal.snapshot()

    // 门面 → 引擎环境映射。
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
            // {{input}} 与记忆六宏（MineChat 原生扩展）：以动态宏覆盖注入，池子由 assemble() 算好此处纯透传。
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
                    // JS 存在性配对：无 swipes 且 swipeId=0 ≡ 属性缺席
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

    // 旧单遍扫描（MacroEvaluator.eval 嵌套宏体回调）。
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

    // 旧「最后一条指定角色消息」（MacroEvaluator 回调）。
    internal fun lastOf(role: String): String {
        for (m in chat.asReversed()) if (m.role == role) return m.content
        return ""
    }

    internal companion object {
        // Python CST = timezone(timedelta(hours=8))，nowProvider 默认时区。
        val CST: ZoneOffset = ZoneOffset.ofHours(8)

        // '\x00TRIM\x00' NUL 哨兵（MacroEvaluator 引用）。
        val TRIM_MARK = 0.toChar() + "TRIM" + 0.toChar()

        // 允许一层嵌套的宏体（findUnresolved 仍活用；旧 pass 共用）。
        val MACRO_RE = Regex("""\{\{((?:[^{}]|\{\{[^{}]*?\}\})*?)\}\}""", RegexOption.DOT_MATCHES_ALL)
    }
}