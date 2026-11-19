package com.mine.minechat.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

// 自定义字体组：英文与汉字各有首选文件，缺字可由另一槽或系统补上。
@Serializable
data class CustomFontGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val latinPath: String = "",
    val cjkPath: String = "",
)
