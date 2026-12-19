package com.mine.mio.core.domain.attachment.filekind

import com.mine.mio.core.domain.attachment.AttachmentPaths
import java.io.File

// 附件归一化器（prompt 面）：Document part → 模型可见文本，八型一漏斗——
// Text 内联（帽 [INLINE_CAP_BYTES]，超帽截断带尾注）、其余七型一行占位符（型 + 名 + 大小）。
// 消费方 = ChatInputMapper.documentAsPrompt（historyOf / userInputOf / previewOf 三个读点全走这一漏斗）。
// [ERROR] 语义与旧 readDocumentText 逐字一致（ChatInputMapperAttachmentTest 钉死）。
// 进程内 LRU（键 = 路径、显示名、大小、mtime）：agent 循环每步组装与历史行重复读全走缓存，不再逐轮重读盘。
object DocumentPromptText {

    // 文本内联帽（字节）：聊天附件是给模型看的，不是给工具续读的（workenv 512KB 续读通道独立存在）
    const val INLINE_CAP_BYTES: Int = 256 * 1024

    fun of(url: String, fileName: String): String =
        resolve(url, fileName)?.text ?: "[ERROR: 文件不存在]"

    fun videoMimeOf(url: String, fileName: String): String? =
        resolve(url, fileName)?.videoMime

    private fun resolve(url: String, fileName: String): Rendered? {
        val path = AttachmentPaths.localPathOf(url) ?: return null
        val file = File(path)
        if (!file.isFile) return null
        val key = CacheKey(path, fileName, file.length(), file.lastModified())
        cache.get(key)?.let { return it }
        val rendered = render(file, fileName)
        cache.put(key, rendered)
        return rendered
    }

    private fun render(file: File, fileName: String): Rendered {
        val cls = FileClassifier.classify(file)
        val text = when (cls.kind) {
            FileKind.Text -> inline(file, fileName)
            else -> "[${cls.kind.label}: $fileName | ${FileFormats.fmtBytes(file.length())}]"
        }
        return Rendered(text, cls.mime.takeIf { cls.kind == FileKind.Video })
    }

    private data class CacheKey(val path: String, val fileName: String, val size: Long, val modified: Long)
    private data class Rendered(val text: String, val videoMime: String?)

    private fun inline(file: File, fileName: String): String {
        val probeCap = INLINE_CAP_BYTES + 1
        val (head, overflowed) = runCatching {
            file.inputStream().use { stream ->
                val buf = ByteArray(probeCap)
                var offset = 0
                while (offset < buf.size) {
                    val read = stream.read(buf, offset, buf.size - offset)
                    if (read < 0) break
                    offset += read
                }
                if (offset > INLINE_CAP_BYTES) {
                    buf.copyOf(INLINE_CAP_BYTES) to true
                } else {
                    (if (offset == buf.size) buf else buf.copyOf(offset)) to false
                }
            }
        }.getOrElse { return "[ERROR: 读取文件失败]" }

        val text = String(head, Charsets.UTF_8)
        if (!overflowed) {
            return template(fileName, text)
        }
        // 超帽：只内联开头（截断可能切在多字节字符中间，尾部变替换符——有尾注说明，可接受）
        val actualSize = maxOf(file.length(), INLINE_CAP_BYTES.toLong() + 1L)
        val note = "\n\n（文件共 ${FileFormats.fmtBytes(actualSize)}，超出内联上限 " +
            "${FileFormats.fmtBytes(INLINE_CAP_BYTES.toLong())}，仅内联开头部分）"
        return template(fileName, text + note)
    }

    // 与旧 readDocumentText 模板逐字一致（单行内容形态）；显式拼接不做 trimIndent——
    // 多行正文不再受模板缩进干扰
    private fun template(name: String, body: String): String =
        "## The File: $name\n<file>\n$body\n</file>"

    // 小 LRU：总量帽 2M 字符（≈ 8 条满额内联），线程安全（组装可能来自多条协程）
    private val cache = TextLru(maxChars = 2_000_000)

    private class TextLru(private val maxChars: Int) {
        private val map = LinkedHashMap<CacheKey, Rendered>(16, 0.75f, true)
        private var chars = 0

        @Synchronized
        fun get(key: CacheKey): Rendered? = map[key]

        @Synchronized
        fun put(key: CacheKey, value: Rendered) {
            val old = map.put(key, value)
            chars += value.text.length - (old?.text?.length ?: 0)
            while (chars > maxChars && map.isNotEmpty()) {
                val eldest = map.entries.iterator().next()
                chars -= eldest.value.text.length
                map.remove(eldest.key)
            }
        }
    }
}
