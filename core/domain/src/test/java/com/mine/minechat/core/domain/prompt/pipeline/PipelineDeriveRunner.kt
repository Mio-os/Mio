package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.card.CharacterCardJsonParser
import com.mine.minechat.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.minechat.core.domain.prompt.preset.StPresetMapper
import com.mine.minechat.core.domain.prompt.regex.StRegexMapper
import com.mine.minechat.core.domain.prompt.worldbook.MergeStrategy
import com.mine.minechat.core.domain.prompt.worldbook.MergeTieBreak
import com.mine.minechat.core.domain.prompt.worldbook.StLorebookMapper
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldInfoPosition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * 推算跑手（test 源集，非断言测试）：**不出包**推算「应用会产出什么请求内容」。
 *
 * 输入 = 用例目录（默认 `design/testcases/pipeline/`，`-PderiveDir=` 可换）里的
 * `*.case.json` 清单 + 同目录 **ST 原生材料**（角色卡 PNG/JSON、预设 JSON、
 * lorebook JSON、正则 JSON——原样从 SillyTavern 导出即可，无需转格式）。
 *
 * 链路 = 应用同款：材料经**应用导入同款 mapper**（[CharacterCardJsonParser] /
 * [StPresetMapper] / [StLorebookMapper] / [StRegexMapper]）归一 → 按
 * ChatPromptAssembler 的接线语义组装入参（正则三级 = 卡内嵌→预设内置→全局；
 * 卡内嵌书 = character 桶；本轮输入作末条 user 历史行；config 缺省 = 生产语义
 * cardRequire=["name"]、regexExecute=true）→ [PromptBuilder.build] 十三步全链
 * → 扁平化产出报告（消息 role/slot/content + 采样 + 未替换宏 + 展开轨迹 +
 * messages JSON）。报告写 `<用例目录>/out/<用例名>.txt` 并打印 stdout。
 *
 * ⚠ **与本跑手的预设口径差异（2026-09-23 起）**：应用已按预设归属分叉——未绑定 → 简单路线
 * （[PromptBuilder.buildSimple]，零注入，**在 ST 对拍面之外**）。本跑手是 **ST 对拍工具**，
 * 恒定走 [PromptBuilder.build] 十三步，故仍自留「无预设文件 → [DefaultPresetFactory]」兜底
 * （否则无预设材料的用例无处可比）；`useDefaultPreset=false` 显式走 build() 的裸卡回退分支。
 * 即：**跑手报告不对应「未绑定助手的应用行为」**。
 *
 * 用途：与真实 ST / 应用抓包（netcapture 导出的请求体）逐条 diff，定位 KT 对齐偏差。
 * 注意：{{time}}/{{date}}/{{roll}} 等宏按运行时刻取值（与应用一致，不钉死）。
 */
object PipelineDeriveRunner {

    private const val CASE_SUFFIX = ".case.json"

    /** UTF-8 BOM（ST 导出偶带；剥掉再解析，对照卡解析器的 BOM 处理）。 */
    private val BOM = 0xFEFF.toChar().toString()

    private val PrettyJson = Json { prettyPrint = true }

    /** 扫描用例目录逐个推算；返回 (用例 id, 报告全文)，报告同时落 `out/<id>.txt`。 */
    fun runDir(dir: File): List<Pair<String, String>> {
        val outDir = File(dir, "out").apply { mkdirs() }
        return dir.listFiles { f -> f.isFile && f.name.endsWith(CASE_SUFFIX) }
            .orEmpty().sortedBy { it.name }
            .map { file ->
                val id = file.name.removeSuffix(CASE_SUFFIX)
                val report = runCaseFile(file)
                File(outDir, "$id.txt").writeText(report, Charsets.UTF_8)
                id to report
            }
    }

    /** 单个用例：清单解析 → 材料装载 → 组装 → 全链推算 → 渲染（失败也渲染成报告，不抛出）。 */
    fun runCaseFile(file: File): String {
        val id = file.name.removeSuffix(CASE_SUFFIX)
        return runCatching {
            val manifest = Json.parseToJsonElement(
                file.readText(Charsets.UTF_8).removePrefix(BOM)).jsonObject
            val input = load(manifest, file.parentFile ?: File("."))
            val result = PromptBuilder.build(
                card = input.card, preset = input.preset,
                characterBooks = input.characterBooks, globalBooks = input.globalBooks,
                regexScripts = input.regexScripts, history = input.history,
                config = input.config)
            render(id, input, result)
        }.getOrElse { e ->
            // 失败也渲染成报告，不抛出；附栈轨迹（总帧数 + 栈底 15 帧 = 调用方——
            // StackOverflowError 正则帧成千上万，栈顶无信息量，com.mine 帧在栈底）
            val st = e.stackTrace
            val bottom = st.takeLast(15).joinToString("\n") { "  at $it" }
            "════════ 推算失败 case=$id ════════\n${e::class.java.simpleName}: ${e.message}\nframes=${st.size}\n$bottom\n"
        }
    }

    /** 清单装载完成的 build 入参（materials = 人类可读的材料清单，进报告头）。 */
    private data class DeriveInput(
        val card: PipelineCard,
        val preset: TavernPreset?,
        val characterBooks: List<WorldBook>,
        val globalBooks: List<WorldBook>,
        val regexScripts: List<RegexScript>,
        val history: List<PipelineHistoryMessage>,
        val config: PipelineConfig,
        val materials: List<String>,
    )

    private fun load(m: JsonObject, dir: File): DeriveInput {
        val materials = mutableListOf<String>()

        // ── 角色卡（PNG/JSON 走应用同款解析；内嵌书/内嵌正则随卡带出，按开关取用） ──
        var card = PipelineCard()
        var cardBook: WorldBook? = null
        var cardScripts: List<RegexScript> = emptyList()
        m.strOr("card")?.let { name ->
            val f = materialFile(dir, name)
            val parsed = CharacterCardJsonParser.parse(f.name, f.readBytes())
            val fd = parsed.fields
            card = PipelineCard(
                name = fd.name, description = fd.description, personality = fd.personality,
                scenario = fd.scenario, firstMes = fd.firstMessage, mesExample = fd.mesExamples,
                systemPrompt = fd.systemPrompt,
                postHistoryInstructions = fd.postHistoryInstructions,
                creatorNotes = fd.creatorNotes, characterVersion = fd.characterVersion)
            parsed.book?.let { b ->
                cardBook = WorldBook(id = "card-book", name = b.name,
                    ownerAssistantId = "derive", entries = b.entries)
            }
            cardScripts = parsed.regexScripts
            materials += "卡 $name：${fd.name}" +
                "（内嵌书 ${parsed.book?.entries?.size ?: 0} 条 / 内嵌正则 ${cardScripts.size} 条）"
        }

        // ── 预设（ST preset JSON；内置正则另提，进组装序第二级） ──
        var preset: TavernPreset? = null
        var presetScripts: List<RegexScript> = emptyList()
        m.strOr("preset")?.let { name ->
            val el = parseMaterial(dir, name)
            val p = StPresetMapper.map(el, presetId = "derive-$name",
                groupId = m.intOr("presetGroupId", StPresetMapper.DEFAULT_GROUP_ID))
            preset = p
            presetScripts = StRegexMapper.mapPresetBuiltIn(el)
            materials += "预设 $name：挂载 ${p.entries.count { it.mounted }} 条" +
                "（内置正则 ${presetScripts.size} 条）"
        }
        // 跑手自留兜底（**非应用行为**：应用已改为「未绑定 → 简单路线」，不再回落默认预设）：
        // 无预设文件 → DefaultPresetFactory，使 ST 对拍用例恒有预设可比；
        // useDefaultPreset=false 才显式走裸卡回退（PromptBuilder 的 preset=null 分支）
        if (preset == null && m.boolOr("useDefaultPreset", true)) {
            val p = DefaultPresetFactory.create()
            preset = p
            materials += "预设(无文件)：回落应用默认预设「${p.name}」（DefaultPresetFactory）"
        }

        // ── 全局书 / 全局正则（ST 导出文件原样喂 mapper） ──
        val globalBooks = m.strList("globalBooks").map { name ->
            StLorebookMapper.map(parseMaterial(dir, name), bookId = "gb-$name", fallbackName = name)
                .also { materials += "全局书 $name：${it.entries.size} 条" }
        }
        val globalScripts = m.strList("globalRegex").flatMap { name ->
            StRegexMapper.mapMany(parseMaterial(dir, name), fallbackName = name)
                .also { materials += "全局正则 $name：${it.size} 条" }
        }

        // ── 世界书两桶 + 正则三级组装序（= ChatPromptAssembler 语义） ──
        val characterBooks = listOfNotNull(
            cardBook.takeIf { m.boolOr("useCardBook", true) })
        val scripts = buildList {
            if (m.boolOr("useCardRegex", true)) addAll(cardScripts)
            if (m.boolOr("usePresetRegex", true)) addAll(presetScripts)
            addAll(globalScripts)
        }

        // ── 历史 + 本轮输入（输入文本作末条 user 历史行，{{input}} 取它） ──
        val history = buildList {
            (m["history"] as? JsonArray).orEmpty().forEach { el ->
                val h = el.jsonObject
                add(PipelineHistoryMessage(
                    h.str("role"), h.str("content"), h.boolOr("fromCard", false)))
            }
            m.strOr("userInput")?.takeIf { it.isNotBlank() }
                ?.let { add(PipelineHistoryMessage("user", it)) }
        }

        return DeriveInput(card, preset, characterBooks, globalBooks, scripts,
            history, configOf(m), materials)
    }

    /** config 段 → [PipelineConfig]：缺省 = 应用生产语义（只强制 name、脚本即执行）。 */
    private fun configOf(m: JsonObject): PipelineConfig {
        val k = (m["config"] as? JsonObject) ?: JsonObject(emptyMap())
        return PipelineConfig(
            cardRequire = k.strListOr("cardRequire") ?: listOf("name"),
            cardOverride = k.strMap("cardOverride"),
            presetEnabled = k.boolOr("presetEnabled", true),
            presetOnlyEnabled = k.boolOr("presetOnlyEnabled", true),
            usePresetSampling = k.boolOr("usePresetSampling", true),
            wiStrategy = MergeStrategy.fromStName(k.strOr("wiStrategy")),
            wiAscending = k.boolOr("wiAscending", true),
            wiTieBreak = MergeTieBreak.fromStName(k.strOr("wiTieBreak")),
            wiPositionOverrides = (k["wiPositionOverrides"] as? JsonObject)?.mapValues {
                WorldInfoPosition.fromCode(it.value.jsonPrimitive.content.toInt())
            } ?: emptyMap(),
            wiOnlyEnabled = k.boolOr("wiOnlyEnabled", true),
            wiDoActivation = k.boolOr("wiDoActivation", true),
            wiRecursionRounds = k.intOr("wiRecursionRounds", 10),
            wiInjectDepth = k.boolOr("wiInjectDepth", true),
            regexExecute = k.boolOr("regexExecute", true),
            regexPlacements = k.intListOr("regexPlacements")
                ?.mapNotNull { RegexPlacement.fromCode(it) }
                ?: listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT,
                    RegexPlacement.WORLD_INFO),
            regexOnlyNames = k.strList("regexOnlyNames"),
            userName = m.strOr("userName") ?: k.strOr("userName") ?: "User",
            persona = m.strOr("persona") ?: k.strOr("persona") ?: "",
            model = m.strOr("model") ?: k.strOr("model") ?: "",
            historyWrap = k.strMap("historyWrap"),
            extensionPrompts = k.strMap("extensionPrompts"),
            manualTemperature = k.dbl("manualTemperature"),
            manualMaxTokens = k.intN("manualMaxTokens"),
            manualStream = k.boolN("manualStream"),
            squashSystem = k.boolN("squashSystem"),
            dropEmpty = k.boolOr("dropEmpty", true),
        )
    }

    /** 报告：材料清单 + 配置要点 + 扁平化消息（围栏显尾换行）+ 采样 + 宏 + 轨迹 + messages JSON。 */
    private fun render(id: String, input: DeriveInput, r: PipelineResult): String = buildString {
        val c = input.config
        appendLine("════════ 推算产物 case=$id ════════")
        appendLine("── 材料 ──")
        input.materials.forEach { appendLine("  · $it") }
        appendLine("── 配置要点 ──")
        appendLine("  cardRequire=${c.cardRequire} regexExecute=${c.regexExecute}" +
            " placements=${c.regexPlacements.map { it.code }}")
        appendLine("  userName=${c.userName} persona=${c.persona.ifBlank { "(空)" }}" +
            " model=${c.model} preset=${input.preset?.name ?: "(无预设·裸卡回退)"}")
        appendLine("── 消息（${r.messages.size} 条）──")
        r.messages.forEachIndexed { i, msg ->
            appendLine("[$i] role=${msg.role} slot=${msg.slot} chars=${msg.content.length}")
            appendLine("<<<")
            append(msg.content)
            if (!msg.content.endsWith("\n")) appendLine()
            appendLine(">>>")
        }
        appendLine("── 采样（null = 键不进请求体）──")
        val s = r.sampling
        appendLine("  temperature=${s.temperature} topP=${s.topP} topK=${s.topK}" +
            " topA=${s.topA} minP=${s.minP}")
        appendLine("  repetitionPenalty=${s.repetitionPenalty}" +
            " frequencyPenalty=${s.frequencyPenalty} presencePenalty=${s.presencePenalty}")
        appendLine("  maxTokens=${s.maxTokens} stream=${s.stream}")
        appendLine("── 未替换宏（${r.unresolvedMacros.size}）──")
        r.unresolvedMacros.forEach { appendLine("  $it") }
        appendLine("── 预设展开轨迹（${r.trace.size}）──")
        r.trace.forEach { appendLine("  [${it.idx}] ${it.identifier} → ${it.result}") }
        appendLine("── messages JSON（OpenAI 形态；最终请求体键名/方言由网络层按提供商转换）──")
        appendLine(PrettyJson.encodeToString(JsonElement.serializer(), messagesJson(r)))
    }

    private fun messagesJson(r: PipelineResult): JsonElement = JsonArray(r.messages.map { m ->
        JsonObject(mapOf(
            "role" to JsonPrimitive(m.role),
            "content" to JsonPrimitive(m.content)))
    })

    private fun materialFile(dir: File, name: String): File =
        dir.resolve(name).takeIf { it.isFile }
            ?: throw IllegalArgumentException(
                "用例缺材料文件: $name（目录 ${dir.absolutePath}）")

    private fun parseMaterial(dir: File, name: String): JsonElement =
        Json.parseToJsonElement(
            materialFile(dir, name).readText(Charsets.UTF_8).removePrefix(BOM))

    // ── JSON 助手（形状同 PipelineGoldenTest 的 fixture 解码面） ──

    private fun JsonObject.str(key: String) = this[key]!!.jsonPrimitive.content
    private fun JsonObject.strOr(key: String) =
        (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.boolOr(key: String, def: Boolean) =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: def
    private fun JsonObject.boolN(key: String) =
        (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.intOr(key: String, def: Int) =
        (this[key] as? JsonPrimitive)?.intOrNull ?: def
    private fun JsonObject.intN(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.dbl(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.strList(key: String) =
        (this[key] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    private fun JsonObject.strListOr(key: String) =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    private fun JsonObject.intListOr(key: String) =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
    private fun JsonObject.strMap(key: String) =
        (this[key] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }
            ?: emptyMap()
}
