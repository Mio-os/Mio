package com.mine.minechat.core.model

// 内置全局预设 id（BootstrapService 幂等插入）：不可删除、只读，要改 = 复制一份再改；也是 presetId 为空的读时回落落点
const val BUILTIN_PRESET_ID = "builtin_default"

// 注入模式 = ST 注入的唯一入口：路线只由它决定，永不从「绑没绑预设」推导。
// SIMPLE = 原生简单路线（零注入，绑定不消费但可保存）；PRESET = ST 预设路线（预设展开 + 世界书 + 正则全开）。
// 两值封顶，DEFAULT 永久固定 SIMPLE（保险丝，禁改）
enum class PromptMode {
    SIMPLE, PRESET;

    companion object {
        // 永久默认档：SIMPLE（保险丝，禁改）
        val DEFAULT: PromptMode = SIMPLE

        // 库列字符串 → 枚举：未知 / 空 / null 一律回退 DEFAULT（只兜回读意外，不静默丢行）
        fun ofColumn(raw: String?): PromptMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DEFAULT
    }
}
