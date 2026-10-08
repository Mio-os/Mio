package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript

/**
 * 单条脚本的应用记录（格式 = Python 参照 regex_engine.py run() 的 applied dict，derive 输出消费，
 * 字符串逐字保留）。成功 = {name, ok=true, scope, placement[中文名]}；失败 = {name, ok=false, why}。
 */
data class RegexApplied(
    val name: String,
    val ok: Boolean,
    /** 失败原因：'正则编译失败' / '无匹配' / 异常消息（前两者与 Python 字符串逐字一致）。 */
    val why: String? = null,
    /** 成功时记录：脚本 scope（登记元数据，引擎不按 scope 过滤）。 */
    val scope: RegexScope? = null,
    /** 成功时记录：placement 中文显示名（对照 Python PLACEMENT_NAME，含未命中过滤位的全量列表）。 */
    val placements: List<String> = emptyList(),
)

/**
 * run 结果：新文本 + 每脚本应用记录（对照 Python run() 返回的 (text, applied)）。
 * [degraded] = 本次 run 是否因预算降级（只在传 [RegexRunBudget] 时可能为 true；见
 * design/功能/显示换肤通道v2/方案.md D2/D10）。
 */
data class RegexRunResult(
    val text: String,
    val applied: List<RegexApplied>,
    val degraded: Boolean = false,
)

/**
 * ST 正则引擎 —— 执行语义权威源 = ST 前端源码（最高参照）
 * `extensions/regex/engine.js:391-465 runRegexScript/filterString` + `utils.js:1388-1403
 * regexFromString`；Python 参照（st_pipeline/regex_engine.py）仅提供 applied 记录格式，
 * 执行语义与 JS 前端冲突处一律以 ST 为准（活体探针 design/功能/正则宏求值/mining/
 * probe-regex{,2}.mjs 零手推取证，golden 已按 ST 重录）。
 *
 * 核心语义（ST 行号坐标）：
 * - engine.js:393 守卫链：disabled / findRegex 空 / **文本空** → 脚本 no-op（空文本记 '无匹配' =
 *   净效果等价，derive 记录字节兼容；空 findRegex 亦解析失败 → 记 '正则编译失败'）；
 * - utils.js:1391 解析式 `(\/?)(.+)\1([a-z]*)`（非锚定、`.` 不跨 \n）：斜杠式 `/body/flags`；
 *   无斜杠多行 = 第一行片段（multiline_no_slash_truncates 实证）；斜杠式跨行退化为「首行含壳」
 *   （multiline_slash_mangled 实证：g1 回溯为空、body='/a'）；
 * - utils.js:1394 旗标白名单 `[gmixXsuUAJ]` 且无重复；不合格 → :1395 **整串作字面模式**（含斜杠、
 *   无旗标，flag_literal_fallback 实证）；x/X/U/A/J 过白名单但 JS 无此旗标 → :1399 throw → 编译死
 *   （x_flag_dead 实证）；g→全替换、i/s/m→Java 等价、u→Java 无等价（见偏差）；
 * - engine.js:419 `replace(rx, callback)`：无 g 只换第一个匹配，g → 顺序全替换（原文上扫描、
 *   替换产物不回扫；findAll 空匹配自动前进 1 字符 ≡ JS lastIndex++）；
 * - :421 `{{match}}`(gi) → 字面 '$0'（JS 替换串中 '$0' 非特殊模式 = 字面文本，由 :422 拾取为
 *   args[0] = 整段匹配）；
 * - :422 单遍扫描 `\$(\d+)|\$<([^>]+)>`（cascade_sequential_replace 实证无级联）：$10 整体解析
 *   （dollar10 实证）；数字 → args[num]（:420 args=[whole, g1..gn(未参与=undefined), offset,
 *   input]+含命名组时末位 groups 对象 —— 越界 $n 命中 offset/输入全文/groups 对象 = JS 弱类型
 *   怪癖，offset_quirk=a1c / string_quirk=aabcc / groups_object_quirk=TypeError 活体实证）；
 *   命名 → args.last[name]（:428-429；未声明/未参与/模式无命名组 → falsy → ''）；
 * - :433 falsy（undefined/空串/offset 0）→ ''（unparticipated 实证，Python 保留占位符 = 失真）；
 *   :438 truthy 值一律过 filterString（**含 $0/{{match}} 与命名组**，trim_on_named_and_match_js
 *   = hi|hi 实证；Python「只 trim 数字组」= 参照失真）；
 * - :457-464 filterString：trimStrings 每条目先过 substituteParams（:460 宏折算，
 *   trim_entry_macro_folded_v2=[ab] 实证）再逐条字面删除（:461；空条目 = 恒等）；
 * - :444 每 match 拼装产物整体过 substituteParams（宏求值）—— 本引擎以 [macroEval] 钩子承载：
 *   null = 字面（golden 回放契约；素材零宏命中已扫描实证 → derive/pipeline golden 中性），
 *   生产调用方传 TavernMacroResolver（≡ ST 实时宏上下文）。
 *
 * 不消费的元数据（组装层判定，见 pipeline/PipelineRegexRouting）：markdownOnly/promptOnly、
 * minDepth/maxDepth、substituteRegex（恒按 NONE 字面；三态升级 = 另行任务，裁决 B）。
 *
 * 已知偏差（全部非素材分支，文档化）：
 * - filterString 第三参 characterOverride（:460 name2Override，trim 条目 {{user}} 按消息角色名
 *   覆盖）未实现 —— 本 App 宏上下文无 per-call override 入口；
 * - ST 越界 args 怪癖抛 TypeError 会崩整条渲染链（:375 上游无 catch）；这里被 run() 捕获 →
 *   记 why=异常消息、脚本 no-op、继续下一条；异常消息取活体实证原文（groups 对象为 null 原型，
 *   字符串化抛 "Cannot convert object to primitive value"，非 '[object Object]'）；
 * - JS 'd' 旗标不在白名单 → 恒走字面回退，hasIndices（末位 indices 参数）语义不可达，不建模；
 * - u 旗标无 Java 等价（按 body 原样编译；差异仅转义校验/代理对边界）；Java 转义校验严于 JS
 *   非 u 模式（如 \q：JS 编译通过、Java 抛）→ 归编译失败；
 * - hasNamed 以 NAMED_GROUP_DECL 扫描 body 近似（Java 无命名组枚举 API）—— 只影响越界
 *   $n+3 病理分支；命名组引用本身经 JVM get(name) 异常判定，精确；
 * - 异常分支 why=异常消息，跨语言文案不同，不进 golden。
 *
 * 文件与预算（2026-10-08 显示换肤通道 v2）：替换回调机件（applyMatches/buildReplacement/
 * buildArgs/jsTruthy/filterString）迁 [RegexReplacement.kt] 原样存放（守单文件 300 行门），
 * 编译产物 + 进程级编译缓存归 [RegexPatternCache]（旧形态每条脚本每帧重编译）。预算可选：
 * 不传 = 现行行为逐字节不变（golden 契约），显示通道传 [RegexRunBudget.Display]，见
 * design/功能/显示换肤通道v2/方案.md D2/D3/D5/D6。
 */
class RegexEngine {

    /**
     * 对 [text] 依次跑 [scripts]。[placements]=只跑生效位置与之有交集的脚本（世界书条目传
     * [RegexPlacement.WORLD_INFO]）；[onlyNames]=只跑名单内脚本；两者 null/空 = 不过滤。
     * [macroEval] = ST :444/:460 substituteParams 钩子（null = 字面，golden 回放契约）。
     * [budget] = 显示通道运行预算（见 [RegexRunBudget]）：null = **现行行为逐字节不变**（提示词/
     * 世界书通道走此路）；非 null 时在**脚本之间**设检查点，超限即停/作废单条并置
     * [RegexRunResult.degraded]（正则跑起来不可中断，故护栏只能落在这里）。
     */
    fun run(
        text: String,
        scripts: List<RegexScript>,
        placements: List<RegexPlacement>? = null,
        onlyNames: List<String>? = null,
        macroEval: ((String) -> String)? = null,
        budget: RegexRunBudget? = null,
    ): RegexRunResult {
        val applied = mutableListOf<RegexApplied>()
        var current = text
        val gate = budget?.let { RegexBudgetGate(it) }
        for (s in scripts) {
            if (s.disabled) continue
            if (!placements.isNullOrEmpty() && s.placement.none { it in placements }) continue
            if (!onlyNames.isNullOrEmpty() && s.name !in onlyNames) continue
            // 预算检查点（脚本粒度之间）：输入超长/累计超时/命中慢名单 → 记一笔后停止，保留已得产物
            gate?.stopReason(current, s)?.let { why ->
                applied += RegexApplied(s.name, ok = false, why = why)
                break
            }
            // ST :393 — !findRegex / !rawString → no-op。空 findRegex 亦过不了解析（. + 需 ≥1 字符）
            // → 归 '正则编译失败'；空文本记 '无匹配'（净效果 = 文本不变，derive 记录字节兼容）
            val compiled = if (current.isEmpty()) null else parsePattern(s.findRegex)
            if (compiled == null) {
                applied += RegexApplied(
                    name = s.name, ok = false,
                    why = if (current.isEmpty()) WHY_NO_MATCH else WHY_COMPILE_FAIL,
                )
                continue
            }
            val before = current
            val scriptStart = if (gate == null) 0L else System.nanoTime()
            val after: String
            try {
                after = applyMatches(current, compiled, s, macroEval)
            } catch (e: Exception) {
                applied += RegexApplied(s.name, ok = false, why = e.message ?: e.toString())
                continue
            }
            // 产物闸门（D3 修订）：只拦失控产物（绝对长度超限），不拦合法膨胀——该条作废、产物不回写、继续下一条
            if (gate != null && gate.outputTooLarge(after)) {
                applied += RegexApplied(s.name, ok = false, why = WHY_BUDGET_OUTPUT)
                continue
            }
            current = after
            gate?.onScriptDone(s, scriptStart)
            applied += if (current != before) {
                RegexApplied(
                    name = s.name, ok = true, scope = s.scope,
                    placements = s.placement.map { PLACEMENT_NAME.getValue(it) },
                )
            } else {
                RegexApplied(s.name, ok = false, why = WHY_NO_MATCH)
            }
        }
        return RegexRunResult(current, applied, degraded = gate?.degraded == true)
    }

    /**
     * utils.js:1388-1403 regexFromString 逐字复刻（probe-regex2 活体实证）：
     * :1391 解析式无匹配（空串/纯换行等）→ JS 端 m[3] 取属性抛 TypeError → catch → undefined →
     * 编译失败；:1394 旗标非空且（含重复字符或白名单外字符）→ :1395 RegExp(input) 整串字面模式；
     * :1399 new RegExp(body, flags)：x/X/U/A/J → JS 必抛 → 编译失败；i→CASE_INSENSITIVE+
     * UNICODE_CASE（对齐 JS Unicode 大小写折叠）、s→DOTALL、m→MULTILINE、g→[Compiled.global]、
     * u→Java 无等价不映射。
     */
    private fun parsePattern(pat: String): CompiledRegex? {
        RegexPatternCache.get(pat)?.let { return it }
        val m = PARSE_FORM.find(pat) ?: return null
        val flags = m.groupValues[3]
        if (flags.isNotEmpty() && !FLAGS_VALID.matches(flags)) {
            // :1395 整串作字面模式（含斜杠）、无旗标（flag_literal_fallback / dup / uppercase / v 实证）
            return cacheCompiled(
                pat,
                runCatching {
                    CompiledRegex(Regex(pat), global = false, hasNamed = NAMED_GROUP_DECL.containsMatchIn(pat))
                }.getOrNull(),
            )
        }
        if (flags.any { it in JS_MISSING_FLAGS }) return null // JS new RegExp 必抛 → :414 no-op
        val body = m.groupValues[2]
        val inline = buildString {
            if ('i' in flags) append("iu")
            if ('s' in flags) append('s')
            if ('m' in flags) append('m')
        }
        return cacheCompiled(
            pat,
            runCatching {
                CompiledRegex(
                    rx = Regex(if (inline.isEmpty()) body else "(?$inline)$body"),
                    global = 'g' in flags,
                    hasNamed = NAMED_GROUP_DECL.containsMatchIn(body),
                )
            }.getOrNull(),
        )
    }

    /** 编译产物入 [RegexPatternCache] 后回传（null = 编译死，不入缓存）。 */
    private fun cacheCompiled(pat: String, compiled: CompiledRegex?): CompiledRegex? {
        compiled?.let { RegexPatternCache.put(pat, it) }
        return compiled
    }

    companion object {
        /** 与 Python why='正则编译失败' 逐字一致（derive 输出消费）。 */
        const val WHY_COMPILE_FAIL = "正则编译失败"

        /** 与 Python why='无匹配' 逐字一致。 */
        const val WHY_NO_MATCH = "无匹配"

        /** Python PLACEMENT_NAME（0=已废弃 MD_DISPLAY 不建模）。 */
        val PLACEMENT_NAME = mapOf(
            RegexPlacement.USER_INPUT to "用户输入",
            RegexPlacement.AI_OUTPUT to "AI输出",
            RegexPlacement.SLASH to "斜杠命令",
            RegexPlacement.WORLD_INFO to "世界书",
            RegexPlacement.REASONING to "推理块",
        )

        /** utils.js:1391 解析式逐字移植（非锚定、`.` 不跨 \n、\1 回引用；JS /i ≡ [a-zA-Z]）。 */
        private val PARSE_FORM = Regex("""(\/?)(.+)\1([a-zA-Z]*)""")

        /** utils.js:1394 旗标白名单：`[gmixXsuUAJ]` 且无重复字符（逐字移植，含负向先行）。 */
        private val FLAGS_VALID = Regex("""^(?!.*?(.).*?\1)[gmixXsuUAJ]+$""")

        /** 过白名单但 JS RegExp 无此旗标 → new RegExp 必抛 → 编译死（utils.js:1399 → :1400 catch）。 */
        private const val JS_MISSING_FLAGS = "xXUAJ"

        /** 命名组声明扫描（hasNamed 近似，见类 KDoc 偏差；Java 命名规则：字母开头、无下划线）。 */
        private val NAMED_GROUP_DECL = Regex("""\(\?<([a-zA-Z][a-zA-Z0-9]*)>""")
    }
}
