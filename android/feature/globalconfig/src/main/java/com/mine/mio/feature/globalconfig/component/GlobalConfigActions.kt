package com.mine.mio.feature.globalconfig.component

// 本页会打开的弹层枚举（同一时刻只有一个）：只描述开哪一层，不携带值。
// 模型选择不走本枚举：三个模型行各自行内锚定 ModelSelectMenu（2026-11-11 统一换平铺菜单）。
internal enum class GlobalConfigPicker {
    Assistant,
    Preset,
    Regex,
    KnowledgeBase,
    Container,
    // 上下文压缩四弹层。
    CompressPrecompact,
    CompressTrigger,
    CompressKeep,
    CompressRatio,
}

// 页面动作集合：openPicker 只开弹层，write*/clear* 是弹层确认后的唯一写口；全部带默认空实现供 Preview/单测构造。
// 2026-11-09 v2 退役两件：全局记忆整理模型（归宿 = 自动化任务三件套的模型绑定）+ 自动记忆全局开关
// （归宿 = 自动化页「记忆沉淀」任务的 Switch）。
internal class GlobalConfigActions(
    val openPicker: (GlobalConfigPicker) -> Unit = {},
    val writeCompressPrecompact: (Int) -> Unit = {},
    val writeCompressTrigger: (Int) -> Unit = {},
    val writeCompressKeep: (Int) -> Unit = {},
    val writeCompressRatio: (Int) -> Unit = {},
    val writeCompressModel: (String) -> Unit = {},
    val writeChatModel: (String) -> Unit = {},
    val writeDefaultAssistant: (String) -> Unit = {},
    val writePreset: (String) -> Unit = {},
    val writeRegex: (String) -> Unit = {},
    val clearRegex: () -> Unit = {},
    val writeKnowledgeBase: (String) -> Unit = {},
    val writeContainer: (String) -> Unit = {},
    val writeAdvancedImage: (String) -> Unit = {},
    val writeVideo: (String) -> Unit = {},
    val writeImageModel: (String) -> Unit = {},
    val writeSandboxMode: (Boolean) -> Unit = {},
    val writeSandboxNetwork: (Boolean) -> Unit = {},
    val writeAutoCheckpoints: (Boolean) -> Unit = {},
)
