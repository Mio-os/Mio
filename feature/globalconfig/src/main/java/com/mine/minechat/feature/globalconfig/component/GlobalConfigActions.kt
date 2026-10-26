package com.mine.minechat.feature.globalconfig.component

import com.mine.minechat.core.model.PromptMode

/**
 * 本页会打开的弹层（同一时刻只有一个）：只描述「开哪一层」，
 * 不携带任何值——值一律从 `state.config` 现读，确认后才经 [GlobalConfigActions] 的写口落库。
 */
internal enum class GlobalConfigPicker {
    PromptMode,
    Temperature,
    TopP,
    CompressModel,
    CompressTrigger,
    CompressKeep,
    CompressTarget,
    Preset,
    WorldBooks,
    RegexScripts,
    KnowledgeBase,
    WorkEnv,
    ImageModel,
}

/**
 * 页面动作集合（两族）：
 * - `open*` = 只开弹层（不写库）；
 * - `write*` = 弹层确认后的唯一写口，一律转给 VM 的 `ConfigRepository.updateGlobal` 那一跳。
 *
 * 全部带默认空实现：`@Preview` 与单测可直接 `GlobalConfigActions()` 构造，不必堆一屏 lambda。
 */
internal class GlobalConfigActions(
    val openPicker: (GlobalConfigPicker) -> Unit = {},
    val writePromptMode: (PromptMode) -> Unit = {},
    val writeTemperature: (Float?) -> Unit = {},
    val writeTopP: (Float?) -> Unit = {},
    val writeCompressModel: (String) -> Unit = {},
    val writeCompressTrigger: (Int) -> Unit = {},
    val writeCompressKeep: (Int) -> Unit = {},
    val writeCompressTarget: (Int) -> Unit = {},
    val writePreset: (String) -> Unit = {},
    val writeWorldBooks: (List<String>) -> Unit = {},
    val writeRegexScripts: (List<String>) -> Unit = {},
    val toggleWorldBookEnabled: (Boolean) -> Unit = {},
    val toggleRegexEnabled: (Boolean) -> Unit = {},
    val writeKnowledgeBase: (String) -> Unit = {},
    val writeWorkEnv: (String) -> Unit = {},
    val writeImageModel: (String) -> Unit = {},
    val resetToFactory: () -> Unit = {},
)
