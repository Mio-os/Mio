package com.mine.minechat.core.domain.prompt.macro

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Dev-only 双跑 diff（方案.md §6 阶段 6 · D3：迁移期双跑不进 APK——本文件位于 test
 * 源集，永不参与打包）。同一 case 旧引擎与新门面并跑，分歧逐条对照裁决编号：
 *
 * - **旧腿** = 本文件按阶段 6 换芯前 `TavernMacroResolver.apply` 逐字节重建的旧管线
 *   （LEGACY_REPLACEMENTS 四标记 → MAX_ITER=6 定点扫描 `pass` → TRIM 哨兵清理），
 *   求值走门面保留的死代码候命簇（pass/MacroEvaluator/Strftime，生产零引用）；
 * - **新腿** = 门面 [TavernMacroResolver.apply]（新引擎单次 evaluate）；
 * - **裁决基准**：分歧集合 ≡ macro_golden.json 带 note（R/D 编号）用例集合，双向零容忍——
 *   意外差（无 note 分歧）与 note 而未分歧均 fail（旧 Kotlin ≡ 旧 Python golden 为
 *   历史已证事实，故 note⟺expected 变更⟺双腿分歧 三者等价）；
 * - 报告落 `core/domain/build/dual-run-diff.txt`（成败均写）。
 *
 * `{{random}}` 不入库（非确定）、`{{roll}}` 裸宏旧腿为随机数但新腿恒 raw（R-16）故
 * 分歧恒成立、`{{pick}}` 双腿各自确定（R-12）——golden 语料本身已按此约束收录。
 * findUnresolved 双腿共享同一实现（MACRO_RE 仍活），不属双跑对象。
 *
 * 阶段 7（拆旧，待用户明令）删除 MacroEvaluator/Strftime 后，本文件失去双跑对象，随之删除。
 */
class LegacyDualRunDiffTest {

    private val golden: JsonObject = Json.parseToJsonElement(
        requireNotNull(javaClass.classLoader.getResourceAsStream("macro/macro_golden.json"))
            .readBytes().decodeToString()
    ).jsonObject

    // ===== 旧管线重建（换芯前 TavernMacroResolver 伴生对象原件存档，勿改）=====

    private val legacyReplacements = listOf(
        Regex("<USER>", RegexOption.IGNORE_CASE) to "{{user}}",
        Regex("<BOT>", RegexOption.IGNORE_CASE) to "{{char}}",
        Regex("<CHAR>", RegexOption.IGNORE_CASE) to "{{char}}",
        Regex("<GROUP>", RegexOption.IGNORE_CASE) to "{{group}}",
    )
    private val trimSurrounding =
        Regex("""[ \t\r\n]*""" + Regex.escape(TavernMacroResolver.TRIM_MARK) + """[ \t\r\n]*""")
    private val tripleNewline = Regex("""\n{3,}""")
    private val maxIter = 6

    /** 换芯前 apply 原件（120 行版 :49-68）：仅把私有成员改指门面候命簇/本文件常量。 */
    private fun legacyApply(r: TavernMacroResolver, text: String?, doTrim: Boolean = true): String? {
        val source: String = text ?: return text
        if (source.isEmpty()) return source
        var result = source
        for ((pattern, replacement) in legacyReplacements) {
            result = pattern.replace(result, replacement)
        }
        var prev: String? = null
        for (i in 0 until maxIter) {
            result = r.pass(result)
            if (result == prev) break
            prev = result
        }
        if (doTrim && result.contains(TavernMacroResolver.TRIM_MARK)) {
            result = trimSurrounding.replace(result, "")
            result = tripleNewline.replace(result, "\n\n")
        }
        return result.replace(TavernMacroResolver.TRIM_MARK, "")
    }

    // ===== fixture 装配（与 TavernMacroResolverGoldenTest.newResolver 同源）=====

    private fun fixtureResolver(): TavernMacroResolver {
        val ctx = golden["context"]!!.jsonObject
        fun str(key: String) = ctx[key]!!.jsonPrimitive.content
        val resolver = TavernMacroResolver(
            context = MacroContext(
                user = str("user"), char = str("char"), group = str("group"),
                groupNotMuted = str("groupNotMuted"), notChar = str("notChar"),
                description = str("description"), personality = str("personality"),
                scenario = str("scenario"), persona = str("persona"),
                mesExamplesRaw = str("mesExamplesRaw"), charPrompt = str("charPrompt"),
                charInstruction = str("charInstruction"), creatorNotes = str("creatorNotes"),
                charVersion = str("charVersion"), model = str("model"),
                maxPrompt = str("maxPrompt"), input = str("input"), original = str("original"),
            ),
            nowProvider = { ZonedDateTime.parse(golden["fixedNow"]!!.jsonPrimitive.content) },
        )
        resolver.feedChat(
            golden["chat"]!!.jsonArray.map { m ->
                MacroChatMessage(
                    role = m.jsonObject["role"]!!.jsonPrimitive.content,
                    content = m.jsonObject["content"]!!.jsonPrimitive.content,
                )
            }
        )
        golden["outlets"]!!.jsonObject.forEach { (k, v) ->
            resolver.outlets[k] = v.jsonPrimitive.content
        }
        return resolver
    }

    // ===== 双跑 + 报告 =====

    private data class Row(
        val section: String, val index: Int, val input: String,
        val old: String?, val new: String?, val note: String?,
    )

    @Test
    fun dualRunDiffReport() {
        val diverged = mutableListOf<Row>()
        val missingDivergence = mutableListOf<String>()
        var agreed = 0
        var total = 0

        fun judge(section: String, index: Int, case: JsonObject, old: String?, new: String?) {
            total++
            val input = case["input"]!!.jsonPrimitive.content
            val note = case["note"]?.jsonPrimitive?.content
            if (old == new) {
                agreed++
                if (note != null) missingDivergence += "$section[$index] input=[$input] note=[$note]（预期分歧但双腿一致）"
            } else {
                diverged += Row(section, index, input, old, new, note)
            }
        }

        golden["isolated"]!!.jsonArray.forEachIndexed { i, el ->
            val case = el.jsonObject
            val input = case["input"]!!.jsonPrimitive.content
            judge("isolated", i, case, legacyApply(fixtureResolver(), input), fixtureResolver().apply(input))
        }
        golden["noTrim"]!!.jsonArray.forEachIndexed { i, el ->
            val case = el.jsonObject
            val input = case["input"]!!.jsonPrimitive.content
            judge(
                "noTrim", i, case,
                legacyApply(fixtureResolver(), input, doTrim = false),
                fixtureResolver().apply(input, doTrim = false),
            )
        }
        // sequence：双腿各自共享一台实例（变量仓库跨 apply 持久，与 golden 跑法一致）
        val oldShared = fixtureResolver()
        val newShared = fixtureResolver()
        golden["sequence"]!!.jsonArray.forEachIndexed { i, el ->
            val case = el.jsonObject
            val input = case["input"]!!.jsonPrimitive.content
            judge("sequence", i, case, legacyApply(oldShared, input), newShared.apply(input))
        }

        val unexpected = diverged.filter { it.note == null }
        // 唯一合法「note 在案却未分歧」例外：noTrim[0] 'A {{trim}} B' 的 note 是契约注记
        // （doTrim 退役仅保签名，R-6）而非分歧记录——旧腿 doTrim=false 仅剥哨兵 → "A  B"
        // 恰与新腿 R-6（空格不吞、只吞换行）逐字节一致，golden expected 未随重录变更。
        // 其余任何 note 用例必须实际分歧（note⟺expected 变更⟺分歧）。
        val allowedMissing = setOf("noTrim[0]")

        // 报告（成败均写）：build/dual-run-diff.txt
        val report = buildString {
            appendLine("== 新旧引擎双跑 diff 报告（dev-only，方案.md §6 阶段 6 / D3）==")
            appendLine("语料 = macro_golden.json（isolated/noTrim/sequence；unresolved 共享实现不属双跑）")
            appendLine("total=$total agreed=$agreed diverged=${diverged.size} unexpected=${unexpected.size} missingDivergence=${missingDivergence.size}（合法例外 ${allowedMissing.size} 条见测试源码注）")
            appendLine()
            appendLine("-- 分歧明细（每条须命中 note 内 R/D 编号；意外差零容忍）--")
            for (r in diverged) {
                appendLine("[${r.section}#${r.index}] input=[${r.input}]")
                appendLine("  old=[${r.old}]")
                appendLine("  new=[${r.new}]")
                appendLine("  note=${r.note ?: "!! 意外差（无 R/D 编号）!!"}")
            }
            if (missingDivergence.isNotEmpty()) {
                appendLine()
                appendLine("-- note 在案但双腿一致（异常）--")
                missingDivergence.forEach { appendLine(it) }
            }
        }
        File("build").mkdirs()
        File("build/dual-run-diff.txt").writeText(report, Charsets.UTF_8)

        assertEquals(
            emptyList(), unexpected.map { "[${it.section}#${it.index}] input=[${it.input}] old=[${it.old}] new=[${it.new}]" },
            "意外差（分歧无 R/D 编号）——报告 build/dual-run-diff.txt",
        )
        assertEquals(
            emptyList(),
            missingDivergence.filter { it.substringBefore(" input=") !in allowedMissing },
            "note 在案却未分歧（超出合法例外）——报告 build/dual-run-diff.txt",
        )
    }
}
