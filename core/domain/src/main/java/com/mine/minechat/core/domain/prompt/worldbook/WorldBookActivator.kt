package com.mine.minechat.core.domain.prompt.worldbook

// 激活跳过记录（uid + 原因，文案与 Python 参照逐字节一致）。
data class WorldInfoSkip(val uid: String, val reason: String)

// activateRecursive 结果：activated=激活顺序（递归轮新增恒在末尾）；skipped=未激活者统一记「未激活」；rounds=实际轮数。
data class ActivationResult(
    val activated: List<WorldInfoEntry>,
    val skipped: List<WorldInfoSkip>,
    val rounds: Int,
)

// 世界书激活扫描：闸门顺序对照 ST worldinfo.py activate/activate_recursive，关键词判中对照 world-info.js matchKeys。
// 单轮闸门：装饰器 → constant → 主关键词 → 副关键词 × selectiveLogic；关键词判中支持 /pattern/flags 斜杠正则与纯文本（大小写/整词）。
object WorldBookActivator {

    // 递归激活轮数上限（对照 activate_recursive 默认值）。
    const val MAX_ROUNDS = 10

    const val SKIP_DONT_ACTIVATE = "@@dont_activate"
    const val SKIP_NO_KEYS = "无关键词且非常驻"
    const val SKIP_PRIMARY_MISS = "主关键词未命中"
    const val SKIP_NOT_ACTIVATED = "未激活"

    // 副关键词判定失败原因（文案与 Python 参照一致）。
    fun skipSecondary(logic: Int): String = "副关键词未过 selectiveLogic=$logic"

    // selectiveLogic 取值（0=AND_ANY, 1=NOT_ALL, 2=NOT_ANY, 3=AND_ALL）。
    const val LOGIC_AND_ANY = 0
    const val LOGIC_NOT_ALL = 1
    const val LOGIC_NOT_ANY = 2
    const val LOGIC_AND_ALL = 3

    private val DECORATOR = Regex("^(@@\\w+)")

    // 单轮激活扫描：返回 (激活条目, 跳过记录)。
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

    // 递归激活：首轮扫 baseText，此后每轮把已激活内容追加进缓冲再扫未决条目，直到无新增或达 maxRounds。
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

    // 任一非空主关键词命中 → true（空 key 跳过）。
    private fun hitPrimary(e: WorldInfoEntry, text: String): Boolean {
        for (k in e.keys) {
            if (k.isEmpty()) continue
            if (matchKey(text, k, e)) return true
        }
        return false
    }

    // 单 key 判中：斜杠正则命中覆盖一切选项；否则纯文本 × 大小写 × 整词。
    private fun matchKey(text: String, needle: String, e: WorldInfoEntry): Boolean {
        parseRegexKey(needle)?.let { return it.containsMatchIn(text) }   // :339-342 原文 test
        val hay = transformString(text, e.caseSensitive)                 // :345
        val n = transformString(needle, e.caseSensitive)                 // :346
        if (e.matchWholeWords && WHITESPACE.split(n).size == 1) {        // :349-356
            return Regex("(?:^|\\W)(${Regex.escape(n)})(?:\$|\\W)").containsMatchIn(hay)
        }
        return hay.contains(n)                                           // :352-353 / :361-362
    }

    // 大小写变换：caseSensitive 保留原文，否则 toLowerCase。
    private fun transformString(s: String, caseSensitive: Boolean): String =
        if (caseSensitive) s else s.lowercase()

    // 斜杠正则 key 解析：`/pattern/flags` 且可编译 → Regex，否则 null 回落纯文本路径；旗标 i/s/m/y 映射，g/u 不映射。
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

    // 斜杠正则解析式（懒惰体 + 锚定）。
    private val SLASH_FORM = Regex("^/([\\w\\W]+?)/([gimsuy]*)$")

    // 内嵌未转义斜杠拒绝式。
    private val UNESCAPED_SLASH = Regex("(^|[^\\\\])/")

    // 空白切分（多词 key 判定用）。
    private val WHITESPACE = Regex("\\s+")
}
