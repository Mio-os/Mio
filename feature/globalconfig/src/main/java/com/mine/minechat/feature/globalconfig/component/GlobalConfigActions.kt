package com.mine.minechat.feature.globalconfig.component

import com.mine.minechat.core.model.PromptMode

// 本页会打开的弹层枚举（同一时刻只有一个）：只描述开哪一层，不携带值。
internal enum class GlobalConfigPicker {
    PromptMode,
    Preset,
    WorldBook,
    Regex,
    KnowledgeBase,
    WorkEnv,
    ImageModel,
    CompressModel,
    // 全局默认聊天模型。
    ChatModel,
    // 上下文压缩三弹层。
    CompressMode,
    CompressTrigger,
    CompressKeep,
    CompressRatio,
    Temperature,
    TopP,
}

// 页面动作集合：openPicker 只开弹层，write*/clear* 是弹层确认后的唯一写口；全部带默认空实现供 Preview/单测构造。
internal class GlobalConfigActions(
    val openPicker: (GlobalConfigPicker) -> Unit = {},
    val writePromptMode: (PromptMode) -> Unit = {},
    val writeTemperature: (Float?) -> Unit = {},
    val writeTopP: (Float?) -> Unit = {},
    // 压缩方式枚举（true = 自动；存储派生，不新增键）。
    val writeCompressMode: (Boolean) -> Unit = {},
    val writeCompressTrigger: (Int) -> Unit = {},
    val writeCompressKeep: (Int) -> Unit = {},
    val writeCompressRatio: (Int) -> Unit = {},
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
