package com.mine.minechat.core.domain.attachment.filekind

// 魔数嗅探（判定层第 1 层，二进制格式的权威）：只收「长且独特」的签名——
// 弱签名（BMP 的 "BM"、ICO 的 NUL 头）会误伤正常文本，一律不收，交给扩展名表与内容扫描。
// 覆盖面 = 聊天附件与工作区文件的真实分布；生僻格式由扩展名表兜底归类。
object FileMagic {

    data class Hit(val kind: FileKind, val mime: String)

    fun sniff(head: ByteArray): Hit? = when {
        head.has(0, JPEG) -> Hit(FileKind.Image, "image/jpeg")
        head.has(0, PNG) -> Hit(FileKind.Image, "image/png")
        head.has(0, "GIF87a") || head.has(0, "GIF89a") -> Hit(FileKind.Image, "image/gif")
        head.has(0, "RIFF") -> riff(head)
        head.has(0, "%PDF") -> Hit(FileKind.Pdf, "application/pdf")
        head.has(4, "ftyp") -> ftyp(head)
        head.has(0, EBML) -> Hit(FileKind.Video, "video/x-matroska")
        head.has(0, "FLV\u0001") -> Hit(FileKind.Video, "video/x-flv")
        head.has(0, MPEG_TS) && head.has(188, MPEG_TS) && head.has(376, MPEG_TS) ->
            Hit(FileKind.Video, "video/mp2t")
        head.has(0, "OggS") -> Hit(FileKind.Audio, "audio/ogg")
        head.has(0, "fLaC") -> Hit(FileKind.Audio, "audio/flac")
        head.has(0, "#!AMR") -> Hit(FileKind.Audio, "audio/amr")
        head.has(0, "MThd") -> Hit(FileKind.Audio, "audio/midi")
        head.has(0, "ID3") -> Hit(FileKind.Audio, "audio/mpeg")
        head.size >= 2 && head[0] == 0xFF.toByte() && (head[1].toInt() and 0xE0) == 0xE0 ->
            Hit(FileKind.Audio, "audio/mpeg")
        head.has(0, "PK\u0003\u0004") || head.has(0, "PK\u0005\u0006") || head.has(0, "PK\u0007\u0008") ->
            Hit(FileKind.Archive, "application/zip")
        head.has(0, SEVEN_ZIP) -> Hit(FileKind.Archive, "application/x-7z-compressed")
        head.has(0, "Rar!\u001A\u0007") -> Hit(FileKind.Archive, "application/vnd.rar")
        head.has(0, GZIP) -> Hit(FileKind.Archive, "application/gzip")
        head.has(0, "BZh") -> Hit(FileKind.Archive, "application/x-bzip2")
        head.has(0, XZ) -> Hit(FileKind.Archive, "application/x-xz")
        head.has(257, "ustar") -> Hit(FileKind.Archive, "application/x-tar")
        head.has(0, ELF) -> Hit(FileKind.Binary, "application/x-elf")
        head.has(0, "dex\n") -> Hit(FileKind.Binary, "application/x-dex")
        head.has(0, JAVA_CLASS) -> Hit(FileKind.Binary, "application/x-java-class")
        head.has(0, "SQLite format 3") -> Hit(FileKind.Binary, "application/vnd.sqlite3")
        head.has(0, TIFF_LE) || head.has(0, TIFF_BE) -> Hit(FileKind.Image, "image/tiff")
        else -> null
    }

    // RIFF 容器：8..12 位判 WEBP / WAVE / AVI，其余不认（交扩展名表）
    private fun riff(head: ByteArray): Hit? = when {
        head.has(8, "WEBP") -> Hit(FileKind.Image, "image/webp")
        head.has(8, "WAVE") -> Hit(FileKind.Audio, "audio/wav")
        head.has(8, "AVI ") -> Hit(FileKind.Video, "video/x-msvideo")
        else -> null
    }

    // ftyp 容器（8..12 = brand）：HEIC/AVIF 图族 → Image；M4A → Audio；qt → quicktime；
    // 其余品牌（isom/mp41/mp42/avc1/3gp*/dash…）一律 Video——mp4 家族的默认语义
    private fun ftyp(head: ByteArray): Hit? {
        val brand = if (head.size >= 12) String(head, 8, 4, Charsets.US_ASCII) else ""
        return when {
            brand in HEIC_BRANDS -> Hit(FileKind.Image, "image/heic")
            brand == "avif" || brand == "avis" -> Hit(FileKind.Image, "image/avif")
            brand == "M4A " || brand == "M4B " -> Hit(FileKind.Audio, "audio/mp4")
            brand == "qt  " -> Hit(FileKind.Video, "video/quicktime")
            else -> Hit(FileKind.Video, "video/mp4")
        }
    }

    private fun ByteArray.has(offset: Int, sig: ByteArray): Boolean {
        if (size < offset + sig.size) return false
        for (i in sig.indices) if (this[offset + i] != sig[i]) return false
        return true
    }

    private fun ByteArray.has(offset: Int, sig: String) = has(offset, sig.toByteArray(Charsets.US_ASCII))

    private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val EBML = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())
    private val MPEG_TS = byteArrayOf(0x47)
    private val SEVEN_ZIP = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
    private val GZIP = byteArrayOf(0x1F, 0x8B.toByte())
    private val XZ = byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00)
    private val ELF = byteArrayOf(0x7F, 0x45, 0x4C, 0x46)
    private val JAVA_CLASS = byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte())
    private val TIFF_LE = byteArrayOf(0x49, 0x49, 0x2A, 0x00)
    private val TIFF_BE = byteArrayOf(0x4D, 0x4D, 0x00, 0x2A)
    private val HEIC_BRANDS = setOf("heic", "heix", "heim", "heis", "hevm", "hevs", "mif1", "msf1")
}
