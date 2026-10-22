package com.mine.minechat.core.model

/**
 * 内置全局预设 id（播种与保护在 B4 落地，`BootstrapService` 幂等插入）：
 * **不可删除、只读**——要改 = 复制一份再改；既是 [Assistant.presetId] 为空时的读时回落落点，
 * 也是预设路线对拍的基准样本。语义详见 `design/功能/提示词模式路由/方案.md` §3.4。
 */
const val BUILTIN_PRESET_ID = "builtin_default"

/**
 * **注入模式 = ST 注入的唯一入口**（铁律 → `design/claude/st-boundary.md` §1 第 5 条；
 * 方案 → `design/功能/提示词模式路由/方案.md`）。
 *
 * 路线**只由它决定**，永不从「绑没绑预设」推导——「绑了预设就自动切预设路线」属被铁律
 * 明令禁止的隐式推导。生效值 = 会话覆盖（[ChatSession.promptMode]，null = 继承）→
 * 助手（[Assistant.promptMode]）→ [DEFAULT]（SIMPLE）。
 *
 * - [SIMPLE]：原生简单路线（助手级「系统提示」+ 历史，**零注入**）；**绑定不消费但可保存**；
 * - [PRESET]：ST 预设路线（预设展开 + 世界书 + 正则全开）；载荷 = 会话绑定 → 助手绑定 →
 *   内置默认预设（[BUILTIN_PRESET_ID]，读时回落），悬空引用一律继续下沉、可见。
 *
 * ⚠ **两值封顶，禁止第三档**：「精简/完整」式档位选择器 = 变相路线选择器。
 * [DEFAULT] 永久固定 SIMPLE——它是「绑定永不为空不构成默认预设回落」的唯一保险丝
 * （改它 = 推翻 st-boundary §1 全部护栏）。
 */
enum class PromptMode {
    SIMPLE, PRESET;

    companion object {
        /** 永久默认档：SIMPLE（保险丝，见类 KDoc；禁改）。 */
        val DEFAULT: PromptMode = SIMPLE

        /**
         * 库列字符串 → 枚举：正常取值就是枚举名；**未知 / 空 / null 一律回退 [DEFAULT]**——
         * 预览期清库重建无存量脏值，此回退只兜「回读意外」（旧版 APK 回读新版数据），不静默丢行。
         */
        fun ofColumn(raw: String?): PromptMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DEFAULT
    }
}
