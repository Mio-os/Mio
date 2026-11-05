package com.mine.minechat.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

// 自定义字体组：英文/中文两个字体文件槽，运行时合并成一个 FontFamily（英文优先、中文回退）
@Serializable
data class CustomFontGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val latinPath: String = "",
    val cjkPath: String = "",
)