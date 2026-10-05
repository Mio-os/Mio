package com.mine.minechat.core.domain.prompt.worldbook

/** 激活跳过记录（uid + 原因，对照 Python activate skipped 二元组；文案逐字节一致）。 */
data class WorldInfoSkip(val uid: String, val reason: String)

/**
 * [WorldBookActivator.activateRecursive] 结果：
 *  [activated] 激活顺序 = 首轮顺序 + 每轮追加（递归轮新增恒在末尾，方案.md 坑点 3）；
 *  [skipped] 按原条目顺序对未激活者统一记「未激活」（首轮逐条原因在 Python 里被丢弃）；
 *  [rounds] 实际轮数（即使零激活也是 1）。
 */
data class ActivationResult(
    val activated: List<WorldInfoEntry>,
    val skipped: List<WorldInfoSkip>,
    val rounds: Int,
)

/**
 * 激活扫描（闸门顺序对照 worldinfo.py activate / activate_recursive；
 * 关键词判中对照 ST world-info.js `WorldInfoScanner.matchKeys` :337-366）。
 *
 * 判读闸门顺序（严格对照 Python，顺序即语义）：
 *  1. 内容开头装饰器 `@@activate` → 直接激活；`@@dont_activate` → 跳过
 *     （只认开头第一个 `^(@@\w+)` 词元；`@@activation` 不算命中，落到后续闸门）；
 *  2. constant 常驻 → 直接激活（不看关键词）；
 *  3. 主关键词为空 → 跳过「无关键词且非常驻」（keys=[""] 非空能过此闸，死在下一闸）；
 *  4. 主关键词经 [matchKey] 全未命中 → 跳过「主关键词未命中」；
 *  5. 副关键词为空 → 激活；
 *  6. 副关键词非空 → hits 表（滤掉空 key）为空 → 激活；否则按 selectiveLogic
 *     {0=AND_ANY 任一, 1=NOT_ALL 非全部, 2=NOT_ANY 全不, 3=AND_ALL 全部} 判定，
 *     未过 → 跳过「副关键词未过 selectiveLogic=N」。
 *
 * 关键词判中语义（matchKeys，主/副 key 同一套，:337-366）：
 *  1. key 为斜杠正则格式 `/pattern/flags` 且可编译（[parseRegexKey]，ST
 *     parseRegexFromString :2821-2846）→ 对**原文**正则 test，**覆盖一切其它选项**（:339-342）；
 *  2. 否则纯文本：caseSensitive=false 时双侧 lowercase（:268-271 #transformString）；
 *     matchWholeWords=true 且单词 key（`split(/\s+/)` 长度 1）走 `(?:^|\W)…(?:$|\W)`
 *     边界正则，多词 key 退化为子串 includes（:349-363）；否则子串 includes。
 *
 * ST 怪癖（忠实保留）：
 *  - [WorldInfoEntry.selective] 开关**从不被读取**——keysecondary 非空就做逻辑判定；
 *  - probability / useProbability 在 Python 源码是死代码（rng 从未使用），不移植；
 *  - 递归扫描缓冲 buf 随轮次重复增长（已激活内容重复 join），search 语义不变，照抄；
 *  - ST 在 matchKeys 前对 key 做 substituteParams 宏替换 + trim（:4804/:4836）——
 *    MineChat 激活扫描不做宏替换（Python 参照同），trim 由 UI/导入层的逐行 trim 承担。
 *
 * 已知偏差：
 *  - 装饰器 `\w` 在 Java 为 ASCII（与真实 ST 的 JS 一致）；Python 3 `\w` 含 Unicode；
 *  - **匹配核以 ST 为准，不再对拍 Python 参照**：worldinfo.py `_compile` 把一切 key 当
 *    大小写不敏感正则（"a.c" 命中 "aXc"），真实 ST 仅斜杠格式当正则、平文本 key 走字面量
 *    （"a.c" 不命中 "aXc"）——参照失真，比照 PromptBuilder 偏差 5 处理，golden
 *    `activation_gates` 的 expect 已按 ST 语义手工修订（不可用生成器重刷）。
 */
object WorldBookActivator {

    /** 对照 Python activate_recursive 默认 max_rounds。 */
    const val MAX_ROUNDS = 10

    // ── 跳过原因文案（与 Python 逐字节一致，golden 对比）──
    const val SKIP_DONT_ACTIVATE = "@@dont_activate"
    const val SKIP_NO_KEYS = "无关键词且非常驻"
    const val SKIP_PRIMARY_MISS = "主关键词未命中"
    const val SKIP_NOT_ACTIVATED = "未激活"

    /** 副关键词判定失败原因（对照 f'副关键词未过 selectiveLogic={logic}'）。 */
    fun skipSecondary(logic: Int): String = "副关键词未过 selectiveLogic=$logic"

    // ── selectiveLogic 取值（对照 LOGIC dict）──
    const val LOGIC_AND_ANY = 0
    const val LOGIC_NOT_ALL = 1
    const val LOGIC_NOT_ANY = 2
    const val LOGIC_AND_ALL = 3

    private val DECORATOR = Regex("^(@@\\w+)")

    /** 单轮激活扫描：返回 (激活条目, 跳过记录)。 */
    fun activate(
        entries: List<WorldInfoEntry>,
        scanText: String,
    ): Pair<List<WorldInfoEntry>, List<WorldInfoSkip>> {
        val activated = mutableListOf<WorldInfoEntry>()
        val skipped = mutableListOf<WorldInfoSkip>()
        for (e in entries) {
            val dec = DECORATOR.find(e.content)?.groupValues?.get(1)
            if (dec == "@@activate") { activated += e; continue }
            if (dec == SKIP_DONT_ACTIVATE) {
                skipped += WorldInfoSkip(e.uid, SKIP_DONT_ACTIVATE); continue
            }
            if (e.constant) { activated += e; continue }
            if (e.keys.isEmpty()) {
                skipped += WorldInfoSkip(e.uid, SKIP_NO_KEYS); continue
            }
            if (!hitPrimary(e, scanText)) {
                skipped += WorldInfoSkip(e.uid, SKIP_PRIMARY_MISS); continue
            }
            val sec = e.keysecondary
            if (sec.isEmpty()) { activated += e; continue }
            val hits = sec.filter { it.isNotEmpty() }.map { matchKey(scanText, it, e) }
            if (hits.isEmpty()) { activated += e; continue }
            val ok = when (e.selectiveLogic) {
                LOGIC_AND_ANY -> hits.any { it }
                LOGIC_NOT_ALL -> !hits.all { it }
                LOGIC_NOT_ANY -> !hits.any { it }
                else -> hits.all { it }
            }
            if (ok) activated += e
            else skipped += WorldInfoSkip(e.uid, skipSecondary(e.selectiveLogic))
        }
        return activated to skipped
    }

    /**
     * 递归激活（对照 activate_recursive）：首轮扫聊天历史文本；此后每轮把已激活内容追加进
     * 缓冲再扫未决条目，新增追加在 activated 末尾，直到无新增或达 [maxRounds]。
     * 首轮逐条 skip 原因被丢弃（Python 同），最终对所有未激活者按原顺序统一记「未激活」。
     */
    fun activateRecursive(
        entries: List<WorldInfoEntry>,
        baseText: String,
        maxRounds: Int = MAX_ROUNDS,
    ): ActivationResult {
        var activated = activate(entries, baseText).first
        val have = activated.map { it.uid }.toMutableSet()
        var buf = baseText
        var rounds = 1
        while (rounds < maxRounds) {
            buf = buf + "\n" + activated.joinToString("\n") { it.content }
            val nxt = activate(entries.filter { it.uid !in have }, buf).first
            val new = nxt.filter { it.uid !in have }
            if (new.isEmpty()) break
            activated = activated + new
            have += new.map { it.uid }
            rounds++
        }
        val skipped = entries.filter { it.uid !in have }
            .map { WorldInfoSkip(it.uid, SKIP_NOT_ACTIVATED) }
        return ActivationResult(activated, skipped, rounds)
    }

    // ── matchKeys 移植（ST world-info.js :337-366 + parseRegexFromString :2821-2846）──

    /** 任一非空主关键词命中 → true（空 key 跳过，对照 ST :4804 `substituted &&` 短路）。 */
    private fun hitPrimary(e: WorldInfoEntry, text: String): Boolean {
        for (k in e.keys) {
            if (k.isEmpty()) continue
            if (matchKey(text, k, e)) return true
        }
        return false
    }

    /** 单 key 判中（:337-366）：斜杠正则命中覆盖一切选项；否则纯文本 × 大小写 × 整词。 */
    private fun matchKey(text: String, needle: String, e: WorldInfoEntry): Boolean {
        parseRegexKey(needle)?.let { return it.containsMatchIn(text) }   // :339-342 原文 test
        val hay = transformString(text, e.caseSensitive)                 // :345
        val n = transformString(needle, e.caseSensitive)                 // :346
        if (e.matchWholeWords && WHITESPACE.split(n).size == 1) {        // :349-356
            return Regex("(?:^|\\W)(${Regex.escape(n)})(?:\$|\\W)").containsMatchIn(hay)
        }
        return hay.contains(n)                                           // :352-353 / :361-362
    }

    /** #transformString（:268-271）：caseSensitive 保留原文，否则 toLowerCase（JS ≡ Kotlin lowercase）。 */
    private fun transformString(s: String, caseSensitive: Boolean): String =
        if (caseSensitive) s else s.lowercase()

    /**
     * ST parseRegexFromString（:2821-2846）逐行移植：`/pattern/flags` 格式且可编译 → Regex；
     * 否则（格式不符 :2824 / 内嵌未转义斜杠 :2833 / 重复旗标 JS 必抛 / 编译失败 :2843）→
     * null，key 回落纯文本路径。旗标映射同 RegexEngine.parsePattern 决策：
     * i→IGNORE_CASE+UNICODE_CASE（对齐 JS Unicode 大小写折叠）、s→DOTALL、m→MULTILINE、
     * g→单次 test 无语义不映射、y→sticky（test lastIndex=0 ≡ `\A` 锚定，不受 m 影响）、
     * u→Java 无等价不映射（`u` 专属语法编译失败即 null 回字面量，行为安全退化）。
     */
    private fun parseRegexKey(needle: String): Regex? {
        val m = SLASH_FORM.find(needle) ?: return null                    // :2823
        val flags = m.groupValues[2]
        var pattern = m.groupValues[1]
        if (UNESCAPED_SLASH.containsMatchIn(pattern)) return null         // :2833
        if (flags.toSet().size != flags.length) return null               // 重复旗标 JS 必抛 → :2843
        pattern = pattern.replaceFirst("\\/", "/")                        // :2838 JS .replace 只换首个
        val inline = buildString {
            if ('i' in flags) append("iu")
            if ('s' in flags) append('s')
            if ('m' in flags) append('m')
        }
        val body = if ('y' in flags) "\\A(?:$pattern)" else pattern       // sticky → \A 锚定
        return runCatching { Regex(if (inline.isEmpty()) body else "(?$inline)$body") }.getOrNull()
    }

    /** :2823 解析式 `^\/([\w\W]+?)\/([gimsuy]*)$`（懒惰体 + 锚定，JS 回溯语义 Kotlin 同）。 */
    private val SLASH_FORM = Regex("^/([\\w\\W]+?)/([gimsuy]*)$")

    /** :2833 内嵌未转义斜杠拒绝式 `(^|[^\\])\/`。 */
    private val UNESCAPED_SLASH = Regex("(^|[^\\\\])/")

    /** :350 `split(/\s+/)` 等价（JS/Kotlin split 均保留首尾空串，多词 key 判定一致）。 */
    private val WHITESPACE = Regex("\\s+")
}
