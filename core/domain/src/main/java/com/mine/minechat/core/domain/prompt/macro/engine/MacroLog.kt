package com.mine.minechat.core.domain.prompt.macro.engine

/**
 * 宏诊断日志 —— ST `MacroDiagnostics.js` 移植（方案 §10.3）。
 *
 * UI/浏览器专属部分不移植（D4 跳过清单）：onboarding 弹窗、console payload 对象
 * （macroName/range/raw/call/def/error 结构化载荷仅供 DevTools 调试）；
 * [MacroLogEntry] 只保留「类别 + 人类可读 message」——golden 对拍仅消费
 * `[Macro] Warning:` 行（harvest.mjs:221-223 → 三个 Warning 类别）。
 *
 * 类别 → ST console 前缀映射（[MacroLogKind.stPrefix]）：
 * | ST 函数 | 前缀 | 级别 |
 * |---|---|---|
 * | logMacroRuntimeWarning | `[Macro] Warning:` | warn |
 * | logMacroSyntaxWarning | `[Macro] Warning:`（"Lexing/Parsing errors detected"） | warn |
 * | logMacroRegisterWarning | `[Macro] Warning:` | warn |
 * | logMacroInternalError | `[Macro] Error:` | error |
 * | logMacroGeneralError | `[Macro] Error:` | error |
 * | logMacroRegisterError | `[Macro] Registration Error:` | error |
 */
enum class MacroLogKind(val stPrefix: String) {
    /** 宏书写问题（参数错误/未注册/NaN 比较等），宏保持原文（ST RuntimeWarning） */
    RuntimeWarning("[Macro] Warning:"),

    /** 词法/解析错误汇总（ST logMacroSyntaxWarning，message 固定 "Lexing/Parsing errors detected"） */
    SyntaxWarning("[Macro] Warning:"),

    /** 注册期警告（重名覆盖/别名冲突，ST logMacroRegisterWarning） */
    RegisterWarning("[Macro] Warning:"),

    /** 定义/引擎缺陷（handler 抛非 MacroRuntimeError、postProcess 失败等，ST logMacroInternalError） */
    InternalError("[Macro] Error:"),

    /** 引擎级错误（CST 无效、求值抛异常，ST logMacroGeneralError） */
    GeneralError("[Macro] Error:"),

    /** 注册失败，宏不可用（ST logMacroRegisterError） */
    RegisterError("[Macro] Registration Error:"),
    ;

    /** golden 语义：console 含 `[Macro] Warning:` 的行（三个 Warning 类别）。 */
    val isWarning: Boolean get() = stPrefix == "[Macro] Warning:"
}

/** 单条日志（人类可读 message，对应 ST console 第二实参）。 */
data class MacroLogEntry(val kind: MacroLogKind, val message: String)

/** 日志出口（显式参数贯穿 Engine/Registry/Walker —— 与 ST 全局 console 的结构差异见方案 §10.4）。 */
fun interface MacroLog {
    fun log(kind: MacroLogKind, message: String)
}

/** 默认出口：静默丢弃（ST 生产环境 console 无消费者时的等价物）。 */
val SilentMacroLog: MacroLog = MacroLog { _, _ -> }

/** 测试出口：收集全部条目（golden warning 断言 = 条数 + 「prefix message」前缀逐条对拍，ST console payload 剥离）。 */
class CollectingMacroLog : MacroLog {
    private val _entries = ArrayList<MacroLogEntry>()
    val entries: List<MacroLogEntry> get() = _entries
    val warnings: List<MacroLogEntry> get() = _entries.filter { it.kind.isWarning }

    override fun log(kind: MacroLogKind, message: String) {
        _entries += MacroLogEntry(kind, message)
    }
}

/**
 * 宏运行时错误（ST createMacroRuntimeError：Error + name='MacroRuntimeError' +
 * isMacroRuntimeError 标记）。由 Registry.executeMacro 在 strictArgs/类型校验失败时抛出，
 * Engine.resolveMacro 捕获 → RuntimeWarning → 宏保持原文。
 * ST 挂载的 macroName/macroRange/macroCall/macroDefinition 调试元数据不移植（禁冗余）。
 */
class MacroRuntimeError(message: String) : RuntimeException(message)
