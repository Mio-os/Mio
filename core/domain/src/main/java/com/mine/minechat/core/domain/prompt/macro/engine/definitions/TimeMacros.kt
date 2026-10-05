package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.HumanizeDuration
import com.mine.minechat.core.domain.prompt.macro.engine.MacroAlias
import com.mine.minechat.core.domain.prompt.macro.engine.MacroCoercion
import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEnv
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEnvMessage
import com.mine.minechat.core.domain.prompt.macro.engine.MacroExecutionContext
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.minechat.core.domain.prompt.macro.engine.MacroUnnamedArgDef
import com.mine.minechat.core.domain.prompt.macro.engine.MomentFormat
import com.mine.minechat.core.domain.prompt.macro.engine.MomentTime
import com.mine.minechat.core.domain.prompt.macro.engine.UnnamedArgsDefs

/**
 * 时间宏 —— ST `definitions/time-macros.js` 移植（方案 §3/D7=B/D8=A）。
 *
 * moment() = en locale（D7=B：ST public/ 全目录零 locale 设置）；「now」= MacroEnv.nowMillis
 * 注入（golden 固定时刻确定性；阶段 6 门面接真实时钟）。MomentFormat 实现 moment token
 * 子集（D8=A，含 Do 序数；R-22）。旧语法 {{time_UTC±N}} 由引擎 PRE p10 legacy-time-syntax
 * 重写为 {{time::UTC±N}}（MacroEngine.kt，阶段 3 已移植），本文件只实现新语法消费端。
 *
 * 逐字节细节：UTC 正则**大小写敏感**（utc+2 不匹配 → 本地 LT）；parseInt NaN 检查为死分支
 * （捕获组已保证纯数字）照实保留；timeDiff = moment(left).diff(moment(right)) **带符号**
 * 毫秒差（文档宣称绝对值 —— 源码为准）；无效入参 → duration NaN → 'Invalid date'。
 */
internal fun registerTimeMacros(registry: MacroRegistry) {

    // {{time}} / {{time::UTC+2}} -> LT（en：'5:00 PM'）
    registry.registerMacro("time", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(
            MacroUnnamedArgDef(name = "offset", optional = true, defaultValue = "null"),
        )),
        handler = { ctx ->
            val offsetSpec = ctx.unnamedArgs.getOrNull(0)
            if (offsetSpec.isNullOrEmpty()) {
                localFormat(ctx, "LT") // !offsetSpec → moment().format('LT')
            } else {
                val match = UTC_OFFSET.matchEntire(offsetSpec)
                val offset = match?.let { MacroCoercion.jsToNumber(it.groupValues[1]) } // ≡ parseInt(m[1],10)（纯数字捕获组）
                if (offset == null || offset.isNaN()) {
                    localFormat(ctx, "LT") // 不匹配 / NaN → LT
                } else {
                    // moment().utc().utcOffset(offset).format('LT')
                    MomentFormat.format(MomentTime.utcOffset(ctx.env.nowMillis, offset), "LT")
                }
            }
        },
    ))

    // {{date}} -> LL（en：'September 14, 2026'）
    registry.registerMacro("date", MacroDefinitionOptions(handler = { localFormat(it, "LL") }))

    // {{weekday}} -> dddd（en：'Monday'）
    registry.registerMacro("weekday", MacroDefinitionOptions(handler = { localFormat(it, "dddd") }))

    // {{isotime}} -> HH:mm
    registry.registerMacro("isotime", MacroDefinitionOptions(handler = { localFormat(it, "HH:mm") }))

    // {{isodate}} -> YYYY-MM-DD
    registry.registerMacro("isodate", MacroDefinitionOptions(handler = { localFormat(it, "YYYY-MM-DD") }))

    // {{datetimeformat::format}} -> moment().format(format)（D8=A moment token）
    registry.registerMacro("datetimeformat", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "format"))),
        handler = { ctx -> localFormat(ctx, ctx.unnamedArgs[0]) },
    ))

    // {{idleDuration}} -> humanize(now − 末条用户消息 send_date)，无后缀；无时间戳 → 'just now'
    registry.registerMacro("idleDuration", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("idle_duration", visible = false)),
        handler = { ctx -> getTimeSinceLastMessage(ctx.env) },
    ))

    // {{timeDiff::left::right}} -> humanize(带符号差, true)
    registry.registerMacro("timeDiff", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(
            MacroUnnamedArgDef(name = "left"),
            MacroUnnamedArgDef(name = "right"),
        )),
        handler = { ctx ->
            val left = MomentTime.parse(ctx.unnamedArgs[0])
            val right = MomentTime.parse(ctx.unnamedArgs[1])
            if (left == null || right == null) {
                HumanizeDuration.humanize(null, withSuffix = true) // moment(invalid) → duration NaN
            } else {
                HumanizeDuration.humanize(left - right, withSuffix = true)
            }
        },
    ))
}

/** moment() 本地格式化（now = env.nowMillis，本地时区）。 */
private fun localFormat(ctx: MacroExecutionContext, pattern: String): String =
    MomentFormat.format(MomentTime.local(ctx.env.nowMillis), pattern)

/**
 * ST getTimeSinceLastMessage：倒序扫描跳过系统消息；首个非系统消息只置 takeNext，
 * 其后的首条用户消息 = 目标（典型 [user, assistant] 结尾即最后一条用户消息）。
 * send_date truthy（非 null 非 0）→ humanize(now.diff(send_date))；否则 'just now'。
 */
private fun getTimeSinceLastMessage(env: MacroEnv): String {
    var lastMessage: MacroEnvMessage? = null
    var takeNext = false
    for (message in env.messages.asReversed()) {
        if (message.isSystem) continue
        if (message.isUser && takeNext) {
            lastMessage = message
            break
        }
        takeNext = true
    }
    val sendDate = lastMessage?.sendDate
    return if (sendDate != null && sendDate != 0L) {
        HumanizeDuration.humanize(env.nowMillis - sendDate, withSuffix = false)
    } else {
        "just now" // !lastMessage?.send_date → 兜底
    }
}

/** ST `/^UTC([+-]\d+)$/`（matchEntire ≡ 全锚定；大小写敏感照实）。 */
private val UTC_OFFSET = Regex("UTC([+-]\\d+)")
