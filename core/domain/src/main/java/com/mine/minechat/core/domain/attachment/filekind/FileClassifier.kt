package com.mine.minechat.core.domain.attachment.filekind

import java.io.File

// 文件归一化判定器（三源合判，2026-11-13）：魔数（权威）→ 扩展名表（归类）→ 内容扫描（兜底）。
// 冲突裁定：① 魔数命中 → 魔数赢（.txt 改名的 mp4 判 Video；zip 族由扩展名细分 docx/apk）；
// ② 魔数不中 + 后缀已知 → 后缀定类型；③ 未知/无后缀 → 内容扫描定文本/二进制。
// 安全不变式：FileKind.Text 是「可进文本通道」的唯一准入证——后缀判 Text 还须头块无 NUL
// （git/VS Code 同款：文本绝无 NUL），伪装文本一律降级 Binary。
object FileClassifier {

    // 头块嗅探长度：魔数判定 + NUL 带检 + 控制字符率共用
    const val SNIFF_HEAD_BYTES: Int = 8 * 1024

    // 判定产物：型 + best-effort mime + 判据来源（诊断/日志用）
    data class Classification(val kind: FileKind, val mime: String, val source: Source)

    enum class Source { MAGIC, EXTENSION, SCAN }

    fun classify(file: File): Classification = classify(file.name, readHead(file))

    fun classify(fileName: String, head: ByteArray): Classification {
        val magic = FileMagic.sniff(head)
        if (magic != null) {
            // zip 族细分：扩展名已知（docx/xlsx/apk/epub…）用扩展名的型；未知 zip 后缀或伪装文本后缀 = Archive
            val kind = if (magic.kind == FileKind.Archive && magic.mime == "application/zip") {
                val extKind = ExtensionTable.kindOf(fileName)
                if (extKind == null || extKind == FileKind.Text) FileKind.Archive else extKind
            } else {
                magic.kind
            }
            return Classification(kind, magic.mime, Source.MAGIC)
        }
        val extKind = ExtensionTable.kindOf(fileName)
        if (extKind != null) {
            // 文本通道准入带：后缀说是文本但头块含 NUL = 改名的二进制，降级 Binary
            if (extKind == FileKind.Text && containsNul(head)) {
                return Classification(FileKind.Binary, FileKind.Binary.defaultMime, Source.SCAN)
            }
            return Classification(extKind, extKind.defaultMime, Source.EXTENSION)
        }
        // 未知后缀/无后缀 → 内容扫描
        val kind = if (looksTextual(head)) FileKind.Text else FileKind.Binary
        return Classification(kind, kind.defaultMime, Source.SCAN)
    }

    // 纯表查（零 IO）：预算估算等「宁可粗不可慢」的场合；无头块可检，不判伪装文本
    fun kindByExtension(fileName: String): FileKind? = ExtensionTable.kindOf(fileName)

    // NUL 带检：文本绝无 NUL（git 的二进制判据同款）
    fun containsNul(head: ByteArray): Boolean {
        for (b in head) if (b == 0.toByte()) return true
        return false
    }

    // 内容扫描（未知后缀兜底）：无 NUL 且控制字符率 ≤10% 判文本；空文件按文本
    internal fun looksTextual(head: ByteArray): Boolean {
        if (head.isEmpty()) return true
        if (containsNul(head)) return false
        var control = 0
        for (b in head) {
            val c = b.toInt() and 0xFF
            // 白名单：TAB/LF/CR/FF/BS 是文本合法控制字符
            if (c < 0x20 && c != 0x09 && c != 0x0A && c != 0x0D && c != 0x0C && c != 0x08) control++
        }
        return control * 10 <= head.size
    }

    // 读头块（最多 maxBytes）；读失败返回空数组——分类回落扩展名，绝不因嗅探失败丢附件
    fun readHead(file: File, maxBytes: Int = SNIFF_HEAD_BYTES): ByteArray = runCatching {
        file.inputStream().use { stream ->
            val buf = ByteArray(maxBytes)
            var offset = 0
            while (offset < buf.size) {
                val read = stream.read(buf, offset, buf.size - offset)
                if (read < 0) break
                offset += read
            }
            if (offset == buf.size) buf else buf.copyOf(offset)
        }
    }.getOrDefault(ByteArray(0))
}
