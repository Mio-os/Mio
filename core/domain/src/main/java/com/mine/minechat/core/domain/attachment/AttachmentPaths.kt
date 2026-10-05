package com.mine.minechat.core.domain.attachment

import java.net.URI

/**
 * 附件 url ↔ 本地绝对路径 的转换规则，**唯一实现处**：`core/repository/AttachmentRepositoryImpl`（差集清扫
 * 的引用比对）与 feature 层（发送改名前后的 url 重写、待发附件丢弃）必须走同一套规则——两边对同一行数据
 * 得出不同答案的后果是**真被引用的文件被判成孤儿删掉**，是丢用户数据，不是少收一个垃圾。
 *
 * ⚠ 必须**解码**之后再比：落库用的是 `Uri.fromFile(file).toString()`，它会对空格、`+`、非 ASCII 等做百分号
 * 转义（物理名保留原扩展名，可能出现中文），拿转义串去比 `File.absolutePath` 必然不等。
 * 解码用 [java.net.URI]（纯 JVM，不引 Android——core:domain 是零 Android 依赖的纯 Kotlin 模块）；
 * 解析失败（例如路径里有未转义的裸空格）退回裸剥前缀：宁可少收一个垃圾，不可误删一个真文件。
 */
object AttachmentPaths {

    /** 附件 url 的协议前缀。 */
    const val FileProtocolPrefix = "file://"

    /** `file://` url → 本地绝对路径；非 `file://`（远端 url / 空串）返回 null（= 引用不到任何本地文件）。 */
    fun localPathOf(url: String): String? {
        if (!url.startsWith(FileProtocolPrefix)) return null
        val decoded = runCatching { URI(url).path }.getOrNull()
        return decoded ?: url.removePrefix(FileProtocolPrefix)
    }
}