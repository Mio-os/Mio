package com.mine.minechat.core.knowledge.chunk

// 文本抽取（一期 txt/md）：统一 UTF-8 解码 + 去 BOM，不按 mime 拒收。
// 内容为空/全空白抛可读异常，不静默产零块文档。
object DocParser {

    private const val UTF8_BOM = '\uFEFF'

    fun decode(bytes: ByteArray): String = bytes.toString(Charsets.UTF_8).removePrefix(UTF8_BOM.toString())

    // 抽取纯文本；空白内容抛可读异常。
    fun parse(mime: String, bytes: ByteArray): String {
        val text = decode(bytes)
        if (text.isBlank()) error("文件内容为空或无法解析为文本")
        return text
    }
}
