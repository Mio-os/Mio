package com.mine.minechat.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * 自定义字体组：用户分别导入「英文字体」与「中文字体」两个 .ttf/.otf 文件，
 * 运行时由 designsystem 的 [resolveCustomFontFamily] 合并成一个 FontFamily（英文槽优先、中文槽回退）。
 * 持久化方式与 [CustomTheme] 一致：整体列表 JSON 字符串落 DataStore。
 *
 * @property id 唯一标识，同时可作为 [FontSettings.fontGroupId] 被选中。
 * @property name 字体组名称。
 * @property latinPath 英文字体文件的绝对路径；空串 = 该槽未设置（回退系统默认）。
 * @property cjkPath 中文字体文件的绝对路径；空串 = 该槽未设置（回退系统默认）。
 */
@Serializable
data class CustomFontGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val latinPath: String = "",
    val cjkPath: String = "",
)