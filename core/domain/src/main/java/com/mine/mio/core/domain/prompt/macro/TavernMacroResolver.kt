package com.mine.mio.core.domain.prompt.macro

import com.mine.mio.core.domain.prompt.macro.engine.DynamicMacroStringValue
import com.mine.mio.core.domain.prompt.macro.engine.MacroEngine
import com.mine.mio.core.domain.prompt.macro.engine.MacroEnvBuilder
import com.mine.mio.core.domain.prompt.macro.engine.MacroEnvCharacter
import com.mine.mio.core.domain.prompt.macro.engine.MacroEnvMessage
import com.mine.mio.core.domain.prompt.macro.engine.MacroEnvRawContext
import com.mine.mio.core.domain.prompt.macro.engine.MacroEnvSettings
import com.mine.mio.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.mio.core.domain.prompt.macro.engine.MacroVariableStores
import com.mine.mio.core.domain.prompt.macro.engine.MapVariableStore
import com.mine.mio.core.domain.prompt.macro.engine.definitions.registerBuiltinMacros
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.random.Random

// 宏门面：内部委托 MacroEngine（ST Macros 2.0 纯 Kotlin 移植）单次 evaluate，供 PromptBuilder / PipelineWorldInfo / ChatGreetingSeeder 三触点使用。
// 有状态：变量仓库/聊天历史/outlets 跨 apply 保留，同一组装流程必须共享同一实例。
class TavernMacroResolver(
    val context: MacroContext = MacroContext(),
    internal val nowProvider: () -> ZonedDateTime = { ZonedDateTime.now(CST) },
    internal val random: Random = Random.Default,
    private val nativeMacroContributors: List<(MacroContext) -> Map<String, String>> = listOf(MioNativeMacros::resolve),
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
        context.extraMacros.forEach { (name, value) ->
            val key = name.trim()
            if (key.isNotEmpty() && it.getMacro(key) == null) {
                it.registerMacro(
                    key,
                    com.mine.mio.core.domain.prompt.macro.engine.MacroDefinitionOptions(
                        handler = { context.extraMacros[name] ?: value },
                    ),
                )
            }
        }
    }
    private val engine = MacroEngine(registry)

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
                mesExamplesRaw = context.mesExamplesRaw,
                charDepthPrompt = context.charDepthPrompt,
                firstMessage = context.firstMessage,
                alternateGreetings = context.alternateGreetings,
            ),
            // 原生扩展宏由贡献者表注入，开放 MacroProviderRegistry 产出的 extraMacros 后写覆盖（可覆写任意内置宏）。
            dynamicMacros = buildMap {
                nativeMacroContributors.forEach { contributor ->
                    contributor(context).forEach { (name, value) ->
                        val key = name.trim()
                        if (key.isNotEmpty()) put(key, DynamicMacroStringValue(value))
                    }
                }
                context.extraMacros.forEach { (name, value) ->
                    val key = name.trim()
                    if (key.isNotEmpty()) put(key, DynamicMacroStringValue(value))
                }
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
            // {{hasTool::*}} 门禁取值源：注册表查找一律 trim + lowercase，此处同律归一
            toolNames = context.toolNames.mapTo(HashSet()) { it.trim().lowercase() },
        ),
    )

    internal companion object {
        // Python CST = timezone(timedelta(hours=8))，nowProvider 默认时区。
        val CST: ZoneOffset = ZoneOffset.ofHours(8)

        // 允许一层嵌套的宏体（findUnresolved 用）。
        val MACRO_RE = Regex("""\{\{((?:[^{}]|\{\{[^{}]*?\}\})*?)\}\}""", RegexOption.DOT_MATCHES_ALL)
    }
}