package com.mine.minechat.core.backup

import com.mine.minechat.core.domain.repository.DataBackupException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64

/** 公开头：不含任何用户内容，只描述容器与 KDF/AEAD 参数。 */
@Serializable
data class BackupContainerHeader(
    val formatVersion: Int = 2,
    val encrypted: Boolean = false,
    val createdAt: Long = 0,
    val kdf: BackupKdf? = null,
    val aead: BackupAead? = null,
)

@Serializable
data class BackupKdf(
    val algo: String = "PBKDF2WithHmacSHA256",
    val salt: String,
    val iterations: Int,
    val keyBits: Int = 256,
)

@Serializable
data class BackupAead(
    val algo: String = "AES-256-GCM",
    val chunkBytes: Int,
    val totalChunks: Int,
    val plainBytes: Long,
    val cipherLen: Long,
    val nonceBase: String,
    val fileId: String,
)

/** `.mcb` 线的定长前缀：magic + version + flags + headerLen + headerJson + headerSha256。 */
object BackupContainerCodec {
    const val MAGIC = "MINEBK"
    const val HEADER_SHA_BYTES = 32
    const val MAX_HEADER_BYTES = 64 * 1024

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun writeHeader(
        output: OutputStream,
        header: BackupContainerHeader,
    ) {
        val headerBytes = json.encodeToString(BackupContainerHeader.serializer(), header)
            .toByteArray(Charsets.UTF_8)
        require(headerBytes.size <= MAX_HEADER_BYTES) { "备份头过大" }
        val prefix = ByteArrayOutputStream()
        prefix.write(MAGIC.toByteArray(Charsets.US_ASCII))
        prefix.writeInt(header.formatVersion)
        prefix.write(if (header.encrypted) 1 else 0)
        prefix.writeInt(headerBytes.size)
        prefix.write(headerBytes)
        val sha = MessageDigest.getInstance("SHA-256").digest(prefix.toByteArray())
        prefix.write(sha)
        output.write(prefix.toByteArray())
        output.flush()
    }

    fun readHeader(input: InputStream): HeaderRead {
        val buffered = if (input is BufferedInputStream) input else BufferedInputStream(input, 64 * 1024)
        val data = DataInputStream(buffered)
        val magic = ByteArray(MAGIC.length)
        data.readFully(magic)
        if (String(magic, Charsets.US_ASCII) != MAGIC) {
            throw DataBackupException("不是 MineChat 备份文件（文件头不匹配）")
        }
        val version = data.readInt()
        val encrypted = data.readUnsignedByte() == 1
        val headerLen = data.readInt()
        if (headerLen <= 0 || headerLen > MAX_HEADER_BYTES) {
            throw DataBackupException("备份头长度异常")
        }
        val headerBytes = ByteArray(headerLen)
        data.readFully(headerBytes)
        val expectedSha = ByteArray(HEADER_SHA_BYTES)
        data.readFully(expectedSha)

        val actualSha = MessageDigest.getInstance("SHA-256").let { md ->
            md.update(MAGIC.toByteArray(Charsets.US_ASCII))
            md.update(intBytes(version))
            md.update(byteArrayOf(if (encrypted) 1 else 0))
            md.update(intBytes(headerLen))
            md.update(headerBytes)
            md.digest()
        }
        if (!MessageDigest.isEqual(expectedSha, actualSha)) {
            throw DataBackupException("备份头校验失败（文件损坏或被改动）")
        }
        val header = runCatching {
            json.decodeFromString(BackupContainerHeader.serializer(), headerBytes.toString(Charsets.UTF_8))
        }.getOrElse {
            throw DataBackupException("备份头无法解析")
        }
        if (header.formatVersion != version || header.encrypted != encrypted) {
            throw DataBackupException("备份头与版本/加密标识不一致")
        }
        return HeaderRead(header, buffered)
    }

    fun encodeBase64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun decodeBase64(value: String): ByteArray = runCatching { Base64.getDecoder().decode(value) }
        .getOrElse { throw DataBackupException("备份头参数损坏") }

    private fun intBytes(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte(),
    )
}

data class HeaderRead(
    val header: BackupContainerHeader,
    /** 已经越过公开头、位于载荷起点的缓冲流；调用方必须复用它。 */
    val payload: BufferedInputStream,
)

private fun OutputStream.writeInt(value: Int) {
    write(
        byteArrayOf(
            (value ushr 24).toByte(),
            (value ushr 16).toByte(),
            (value ushr 8).toByte(),
            value.toByte(),
        ),
    )
}

private fun DataInputStream.readFullyChecked(buffer: ByteArray) {
    try {
        readFully(buffer)
    } catch (e: EOFException) {
        throw DataBackupException("备份文件被截断", e)
    }
}