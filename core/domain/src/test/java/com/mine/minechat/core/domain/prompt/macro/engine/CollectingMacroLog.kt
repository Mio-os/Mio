package com.mine.minechat.core.domain.prompt.macro.engine

internal data class MacroLogEntry(val kind: MacroLogKind, val message: String)

// 测试出口：收集全部条目，golden 断言用
internal class CollectingMacroLog : MacroLog {
    private val _entries = ArrayList<MacroLogEntry>()
    val entries: List<MacroLogEntry> get() = _entries
    val warnings: List<MacroLogEntry> get() = _entries.filter { it.kind.isWarning }

    override fun log(kind: MacroLogKind, message: String) {
        _entries += MacroLogEntry(kind, message)
    }
}
