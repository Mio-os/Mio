package com.mine.minechat.core.domain.attachment

import com.mine.minechat.core.domain.attachment.filekind.FileClassifier
import com.mine.minechat.core.domain.attachment.filekind.FileMagic
import java.io.File
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** The consumer writes the response exactly once before the provider connection closes. */
fun interface ImageBytes {
    fun writeTo(output: OutputStream)
}

fun saveGeneratedMedia(directory: File, image: ImageBytes): File {
    check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "无法创建图片目录" }
    val temporary = File.createTempFile(".image-", ".tmp", directory)
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        temporary.outputStream().use { image.writeTo(DigestOutputStream(it, digest)) }
        val mime = FileMagic.sniff(FileClassifier.readHead(temporary, 32))?.mime
        val extension = when (mime) {
            "image/png" -> "png"
            "image/jpeg" -> "jpg"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            else -> error("无法识别图片格式")
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        val file = File(directory, "gen_$hash.$extension")
        if (!file.isFile) check(temporary.renameTo(file) || file.isFile) { "无法保存生成图片" }
        return file
    } finally {
        temporary.delete()
    }
}
