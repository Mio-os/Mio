package com.mine.minechat.feature.globalconfig.component

import com.mine.minechat.core.model.PromptMode

/**
 * 本页会打开的弹层（同一时刻只有一个）：只描述「开哪一层」，
 * 不携带任何值——值一律从 `state.config` 现读，确认后才经 [GlobalConfigActions] 的写口落库。
 */
internal enum class GlobalConfigPicker {
    PromptMode,
    Preset,
    WorldBook,
    Regex,
    KnowledgeBase,
    WorkEnv,
    ImageModel,
    CompressModel,
    /** 全局默认聊天模型（2026-10-27「模型选择」分区；候选 = CHAT 型 chatSelectable 同尺）。 */
    ChatModel,
    Compress,
    Temperature,
    TopP,
}

/**
 * 页面动作集合（两族）：
 * - `openPicker` = 只开弹层（不写库）；
 * - `write*` / `clear*` = 弹层确认后的唯一写口，一律转给 VM 的 `ConfigRepository.updateGlobal` 那一跳。
 *
 * 全部带默认空实现：`@Preview` 与单测可直接 `GlobalConfigActions()` 构造，不必堆一屏 lambda。
 */
internal class GlobalConfigActions(
    val openPicker: (GlobalConfigPicker) -> Unit = {},
    val writePromptMode: (PromptMode) -> Unit = {},
    val writeTemperature: (Float?) -> Unit = {},
    val writeTopP: (Float?) -> Unit = {},
    val writeCompressParams: (Int, Int) -> Unit = { _, _ -> },
    val writeCompressModel: (String) -> Unit = {},
    val writeChatModel: (String) -> Unit = {},
    val writePreset: (String) -> Unit = {},
    val writeWorldBook: (String) -> Unit = {},
    val clearWorldBook: () -> Unit = {},
    val writeRegex: (String) -> Unit = {},
    val clearRegex: () -> Unit = {},
    val writeKnowledgeBase: (String) -> Unit = {},
    val writeWorkEnv: (String) -> Unit = {},
    val writeImageModel: (String) -> Unit = {},
)
