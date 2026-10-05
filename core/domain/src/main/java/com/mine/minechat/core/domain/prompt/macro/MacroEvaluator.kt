package com.mine.minechat.core.domain.prompt.macro

import java.math.BigInteger
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * 单个 `{{...}}` 宏体求值（对照 macro_engine.py `MacroEngine._eval` 逐分支复刻，8 组宏）。
 * 未知宏不再返回 null：保留外层 `{{}}`、内层嵌套宏仍解析（ST MacroEngine.js:216-217
 * `return raw` = `{{${call.rawInner}}}`，注释 "nested macros inside rawInner are already resolved"）。
 * 这修复残差 [5]：`{{用户角色名，默认为"{{user}}"}}` → `{{用户角色名，默认为"Mine"}}`
 * （旧实现 return null 致 pass 吐回原始 token、丢弃第 29 行已解析的内层）。
 *
 * 忠实保留的 Python 怪癖：无 `::` 时 `args = 宏体trim`（`name = args = body.strip()`），
 * 因此裸 `{{datetimeformat}}` 输出字面 "datetimeformat"、裸 `{{reverse}}` 反转 "reverse"。
 * 唯一刻意偏差：`{{time_utc::非法偏移}}` Python 会抛异常，这里返回空串（生产健壮性，见 [timeUtc]）。
 */
internal class MacroEvaluator(private val r: TavernMacroResolver) {

    fun eval(rawBody: String): String {
        if (rawBody.startsWith("//")) return ""       // {{//注释}} → 空
        var body = rawBody
        if (body.contains("{{")) body = r.pass(body)  // 允许一层嵌套：{{setvar::k::{{char}}}}
        val parts = body.split("::")
        val name: String
        val args: String
        if (parts.size >= 2) {
            name = parts[0].trim()
            args = body.substringAfter("::")
        } else {
            name = body.trim()
            args = name
        }
        val now = r.nowProvider()
        val c = r.context
        when (name.lowercase()) {
            // ===== 名称 =====
            "user" -> return c.user
            "char" -> return c.char
            "group" -> return c.group
            "groupnotmuted" -> return c.groupNotMuted
            "notchar" -> return c.notChar
            // ===== 角色卡 =====
            "description" -> return c.description
            "personality" -> return c.personality
            "scenario" -> return c.scenario
            "persona" -> return c.persona
            "mesexamplesraw", "mesexamples" -> return c.mesExamplesRaw
            "charprompt" -> return c.charPrompt
            "charinstruction", "jailbreak" -> return c.charInstruction
            "creatornotes" -> return c.creatorNotes
            "charversion" -> return c.charVersion
            // ===== 聊天 =====
            "lastmessage" -> return r.chat.lastOrNull()?.content ?: ""
            "lastusermessage" -> return r.lastOf("user")
            "lastcharmessage" -> return r.lastOf("assistant")
            "lastmessageid" -> return maxOf(0, r.chat.size - 1).toString()
            "firstincludedmessageid", "currentswipeid", "lastswipeid" -> return "0"
            "idle_duration" -> return "0"
            // ===== 时间 =====
            "time" -> return now.format(HMS)
            "date", "isodate" -> return now.format(YMD)
            "weekday" -> return WEEKDAY_CN[now.dayOfWeek.value - 1]
            "isotime" -> return now.truncatedTo(ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            "datetimeformat" -> return Strftime.format(now, args.ifEmpty { DEFAULT_DATETIME_FORMAT })
            "time_utc" -> return timeUtc(now, args)
            "timediff" -> return timeDiff(parts)
            // ===== 变量（有副作用；注意 setglobalvar/addglobalvar 的值不 trim，与局部版不同，对照 Python）=====
            "setvar" -> {
                if (parts.size >= 2) {
                    r.localVars[parts[1].trim()] = parts.drop(2).joinToString("::").trim()
                }
                return ""
            }
            "getvar" -> return r.localVars[args.trim()] ?: ""
            "addvar" -> {
                if (parts.size >= 2) {
                    val k = parts[1].trim()
                    r.localVars[k] = (r.localVars[k] ?: "") + parts.drop(2).joinToString("::").trim()
                }
                return ""
            }
            "incvar" -> return incDec(r.localVars, args.trim(), 1)
            "decvar" -> return incDec(r.localVars, args.trim(), -1)
            "deletevar" -> return remove(r.localVars, args.trim())
            "setglobalvar" -> {
                if (parts.size >= 2) {
                    r.globalVars[parts[1].trim()] = parts.drop(2).joinToString("::")
                }
                return ""
            }
            "getglobalvar" -> return r.globalVars[args.trim()] ?: ""
            "addglobalvar" -> {
                if (parts.size >= 2) {
                    val k = parts[1].trim()
                    r.globalVars[k] = (r.globalVars[k] ?: "") + parts.drop(2).joinToString("::")
                }
                return ""
            }
            "incglobalvar" -> return incDec(r.globalVars, args.trim(), 1)
            "decglobalvar" -> return incDec(r.globalVars, args.trim(), -1)
            "deleteglobalvar" -> return remove(r.globalVars, args.trim())
            // ===== 工具 =====
            "newline" -> return "\n"
            "noop" -> return ""
            "input" -> return c.input
            "reverse" -> return args.reversed()
            "trim" -> return TavernMacroResolver.TRIM_MARK
            // ===== 状态 =====
            "model" -> return c.model
            "maxprompt" -> return c.maxPrompt
            "ismobile" -> return "false"
            // ===== 特殊 =====
            "original" -> return c.original
            "outlet" -> return r.outlets[args.trim()] ?: ""
            "random" -> return randomPick(args)
            "pick" -> return pick(args)
            "roll" -> return roll(args)
        }
        // 未知宏 → 保留外层 {{}}、内层已在上方 r.pass(body) 解析（ST MacroEngine.js:216-217
        // `return raw` = `{{${call.rawInner}}}`：unknown macro keeps syntax, nested already resolved）。
        // body 无内层时 == rawBody，故 {{body}} == 原 token，对纯未知宏是 no-op（golden 不变）。
        return "{{" + body + "}}"
    }

    // ---- 时间辅助 ----

    /** Python `int(args or '8')`：解析失败/空 → 8；非法偏移 Python 会抛异常，这里降级为空串（刻意偏差）。 */
    private fun timeUtc(now: ZonedDateTime, args: String): String {
        val offset = args.trim().toIntOrNull() ?: 8
        val zone = runCatching { ZoneOffset.ofHours(offset) }.getOrNull() ?: return ""
        return now.withZoneSameInstant(zone).format(HMS)
    }

    /** Python `timediff`：两个 ISO 时间差秒数；解析失败或 naive/aware 混用（TypeError）→ 空串。 */
    private fun timeDiff(parts: List<String>): String = runCatching {
        val t1 = parseIso(parts.getOrElse(1) { return@runCatching "" })
        val t2 = parseIso(parts.getOrElse(2) { return@runCatching "" })
        when {
            t1 is Instant && t2 is Instant -> Duration.between(t1, t2).seconds.toString()
            t1 is LocalDateTime && t2 is LocalDateTime -> Duration.between(t1, t2).seconds.toString()
            else -> ""
        }
    }.getOrDefault("")

    /** 对照 `datetime.fromisoformat`：带偏移 / 本地日期时间 / 纯日期，容忍空格分隔符。 */
    private fun parseIso(text: String): Any? {
        val t = text.trim().replace(' ', 'T')
        return runCatching { OffsetDateTime.parse(t).toInstant() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(t) }.getOrNull()
            ?: runCatching { LocalDate.parse(t).atStartOfDay() }.getOrNull()
    }

    // ---- 变量辅助 ----

    /** Python inc/dec：现值可解析则加减，不可解析（ValueError）→ 直接置 delta（inc='1'/dec='-1'）。 */
    private fun incDec(vars: MutableMap<String, String>, key: String, delta: Int): String {
        val current = (vars[key] ?: "0").trim().toIntOrNull()
        vars[key] = (current?.plus(delta) ?: delta).toString()
        return ""
    }

    private fun remove(vars: MutableMap<String, String>, key: String): String {
        vars.remove(key)
        return ""
    }

    // ---- 随机辅助 ----

    /** `{{random::a,b,c}}`：过滤空项后随机选一个；空列表 → 空串。 */
    private fun randomPick(args: String): String {
        val opts = args.split(",").filter { it != "" }
        return if (opts.isEmpty()) "" else opts[r.random.nextInt(opts.size)]
    }

    /** `{{pick::a,b,c}}`：md5(args) 大整数取模，跨语言确定（与 Python hashlib.md5 逐位一致）。 */
    private fun pick(args: String): String {
        val opts = args.split(",").filter { it != "" }
        if (opts.isEmpty()) return ""
        val digest = MessageDigest.getInstance("MD5").digest(args.toByteArray(Charsets.UTF_8))
        val h = BigInteger(1, digest)
        return opts[h.mod(BigInteger.valueOf(opts.size.toLong())).toInt()]
    }

    /** `{{roll::NdM}}`：N 颗 M 面骰求和；N 缺省 1、上限 100；格式不符 → 空串。 */
    private fun roll(args: String): String {
        val m = ROLL_RE.matchEntire(args) ?: return ""
        val count = (m.groupValues[1].toLongOrNull() ?: 1L).coerceIn(0L, 100L).toInt()
        val sides = (m.groupValues[2].toLongOrNull() ?: return "").coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (sides < 1) return ""
        var sum = 0
        repeat(count) { sum += r.random.nextInt(1, sides + 1) }
        return sum.toString()
    }

    private companion object {
        val HMS: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
        val YMD: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)

        /** Python `['周一'…][now.weekday()]`（Monday=0）；Java dayOfWeek.value Monday=1 → 减一对齐。 */
        val WEEKDAY_CN = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
        const val DEFAULT_DATETIME_FORMAT = "%Y-%m-%d %H:%M:%S"
        val ROLL_RE = Regex("""\s*(\d*)d(\d+)\s*""", RegexOption.IGNORE_CASE)
    }
}
