package com.mine.minechat.feature.voice.component

/**
 * 配置目标：两个方向共用同一套弹层与动作集合，用本枚举区分「改的是哪一边」。
 *
 * 为什么不写两个平行的方法族（`openTtsProvider` / `openAsrProvider`）：
 * 两边的弹层形状、开合逻辑、校验完全一致，只是落到不同的配置键。
 * 一个带目标参数的函数族比十二个平行方法更难写错（漏写一个没人发现）。
 */
internal enum class VoiceTarget { Tts, Asr }

/**
 * 页面动作集合。全部带默认空实现：`@Preview` 与单测可直接 `VoiceActions()` 构造。
 *
 * 分两族：
 * - `open*` = 只开弹层，不写库；
 * - `on*` = 唯一写口，一律转给 VM 的单个 setter。
 */
internal class VoiceActions(
    val openProvider: (VoiceTarget) -> Unit = {},
    val openModel: (VoiceTarget) -> Unit = {},
    val openFormat: () -> Unit = {},

    val onTtsModelChange: (String) -> Unit = {},
    val onTtsVoiceChange: (String) -> Unit = {},
    val onTtsMaxCharsChange: (String) -> Unit = {},
    val onAsrModelChange: (String) -> Unit = {},
)
