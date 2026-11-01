package com.mine.minechat.core.knowledge.chunk

/**
 * 文本抽取（一期 txt/md，拍板 2；pdf/docx 后续在此扩分支）。
 * txt/md 同为 UTF-8 文本族：统一解码 + 去 BOM；SAF 对 .md 常报 octet-stream，故不按 mime 拒收，
 * 只兜「解出空白」一种失败（导入侧转文档 FAILED + failReason）。
 */
object DocParser {

    private const val UTF8_BOM = '\uFEFF'

    /** 抽取纯文本；内容为空/全空白抛可读异常（不静默产零块文档）。 */
    fun parse(mime: String, bytes: ByteArray): String {
        val text = bytes.toString(Charsets.UTF_8).removePrefix(UTF8_BOM.toString())
        if (text.isBlank()) error("文件内容为空或无法解析为文本")
        return text
    }
}
