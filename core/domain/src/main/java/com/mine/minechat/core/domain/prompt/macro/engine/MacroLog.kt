package com.mine.minechat.core.domain.prompt.macro.engine

// 宏诊断日志：ST MacroDiagnostics.js 移植，只保留「类别 + 人类可读 message」
// golden 对拍仅消费含 `[Macro] Warning:` 的行
enum class MacroLogKind(val stPrefix: String) {
    // 宏书写问题（参数错误/未注册等），宏保持原文
    RuntimeWarning("[Macro] Warning:"),

    // 词法/解析错误汇总
    SyntaxWarning("[Macro] Warning:"),

    // 注册期警告（重名覆盖/别名冲突）
    RegisterWarning("[Macro] Warning:"),

    // 定义/引擎缺陷
    InternalError("[Macro] Error:"),

    // 引擎级错误（CST 无效、求值抛异常）
    GeneralError("[Macro] Error:"),

    // 注册失败，宏不可用
    RegisterError("[Macro] Registration Error:"),
    ;

    // golden 语义：是否属于 Warning 前缀（三个 Warning 类别）
    val isWarning: Boolean get() = stPrefix == "[Macro] Warning:"
}

// 单条日志（人类可读 message）
data class MacroLogEntry(val kind: MacroLogKind, val message: String)

// 日志出口：显式参数贯穿 Engine/Registry/Walker
fun interface MacroLog {
    fun log(kind: MacroLogKind, message: String)
}

// 默认出口：静默丢弃
val SilentMacroLog: MacroLog = MacroLog { _, _ -> }

// 测试出口：收集全部条目，golden 断言用
class CollectingMacroLog : MacroLog {
    private val _entries = ArrayList<MacroLogEntry>()
    val entries: List<MacroLogEntry> get() = _entries
    val warnings: List<MacroLogEntry> get() = _entries.filter { it.kind.isWarning }

    override fun log(kind: MacroLogKind, message: String) {
        _entries += MacroLogEntry(kind, message)
    }
}

// 宏运行时错误：strictArgs/类型校验失败时抛出，引擎捕获后降级为 RuntimeWarning 并保留宏原文
class MacroRuntimeError(message: String) : RuntimeException(message)
