package com.mine.minechat.core.backup

import com.mine.minechat.core.domain.repository.DataBackupException
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** `.mcb` 的 KDF + 分块 AES-256-GCM；容器头与载荷分离，头可先读、载荷可流式读。 */
object BackupCrypto {
    const val CHUNK_BYTES: Int = 1 shl 20
    const val TAG_BYTES: Int = 16
    const val DEFAULT_ITERATIONS: Int = 600_000
    private const val SALT_BYTES = 16
    private const val NONCE_BASE_BYTES = 8
    private const val FILE_ID_BYTES = 16
    private const val MAX_PLAIN_BYTES = 64L * 1024 * 1024 * 1024
    private const val MIN_ITERATIONS = 100_000
    private const val MAX_ITERATIONS = 2_000_000

    private val random = SecureRandom()

    fun write(
        input: InputStream,
        inputSize: Long,
        output: OutputStream,
        passphrase: String,
        onProgress: (Long) -> Unit,
    ) {
        if (passphrase.isBlank()) writePlain(input, inputSize, output, onProgress)
        else writeEncrypted(input, inputSize, output, passphrase, onProgress)
    }

    private fun writePlain(
        input: InputStream,
        inputSize: Long,
        output: OutputStream,
        onProgress: (Long) -> Unit,
    ) {
        BackupContainerCodec.writeHeader(
            output,
            BackupContainerHeader(
                formatVersion = 2,
                encrypted = false,
                createdAt = System.currentTimeMillis(),
            ),
        )
        copyExact(input, inputSize, output, onProgress)
    }

    private fun writeEncrypted(
        input: InputStream,
        inputSize: Long,
        output: OutputStream,
        passphrase: String,
        onProgress: (Long) -> Unit,
    ) {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonceBase = ByteArray(NONCE_BASE_BYTES).also(random::nextBytes)
        val fileId = ByteArray(FILE_ID_BYTES).also(random::nextBytes)
        val totalChunks = chunkCount(inputSize)
        val cipherLen = inputSize + totalChunks.toLong() * TAG_BYTES
        BackupContainerCodec.writeHeader(
            output,
            BackupContainerHeader(
                formatVersion = 2,
                encrypted = true,
                createdAt = System.currentTimeMillis(),
                kdf = BackupKdf(
                    salt = BackupContainerCodec.encodeBase64(salt),
                    iterations = DEFAULT_ITERATIONS,
                ),
                aead = BackupAead(
                    chunkBytes = CHUNK_BYTES,
                    totalChunks = totalChunks,
                    plainBytes = inputSize,
                    cipherLen = cipherLen,
                    nonceBase = BackupContainerCodec.encodeBase64(nonceBase),
                    fileId = BackupContainerCodec.encodeBase64(fileId),
                ),
            ),
        )
        val key = deriveKey(passphrase, salt, DEFAULT_ITERATIONS)
        val chunked = ChunkedAeadOutputStream(
            output = output,
            key = key,
            nonceBase = nonceBase,
            fileId = fileId,
            totalChunks = totalChunks,
            plainBytes = inputSize,
            chunkBytes = CHUNK_BYTES,
        )
        copyExact(input, inputSize, chunked, onProgress)
        chunked.finish()
    }

    /** 只读公开头，不派生密钥、不解密；用于判断是否需要口令。 */
    fun peek(input: InputStream): BackupContainerHeader =
        try {
            BackupContainerCodec.readHeader(input).header
        } catch (e: EOFException) {
            throw DataBackupException("备份文件被截断", e)
        }

    /** 读头并返回可交给 ZipInputStream 的载荷；[OpenedBackup.finish] 负责把剩余密文排干并验尾。 */
    fun open(input: InputStream, passphrase: String?): OpenedBackup {
        val read = try {
            BackupContainerCodec.readHeader(input)
        } catch (e: EOFException) {
            throw DataBackupException("备份文件被截断", e)
        }
        val header = read.header
        if (!header.encrypted) {
            return OpenedBackup(
                header = header,
                payload = read.payload,
                drain = {
                    val scratch = ByteArray(32 * 1024)
                    while (read.payload.read(scratch) >= 0) {
                        // 排干明文载荷，确保调用方没有因提前停止而留下未读尾部。
                    }
                },
            )
        }
        val password = passphrase?.takeIf { it.isNotBlank() }
            ?: throw DataBackupException("该备份已加密，请输入口令")
        val kdf = header.kdf ?: throw DataBackupException("加密备份缺少 KDF 参数")
        val aead = header.aead ?: throw DataBackupException("加密备份缺少 AEAD 参数")
        if (kdf.algo != "PBKDF2WithHmacSHA256" || kdf.keyBits != 256) {
            throw DataBackupException("不支持的备份 KDF 参数")
        }
        if (kdf.iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            throw DataBackupException("备份 KDF 迭代次数异常")
        }
        if (aead.algo != "AES-256-GCM") throw DataBackupException("不支持的备份加密算法")
        if (aead.chunkBytes <= 0 || aead.chunkBytes > 16 * 1024 * 1024) {
            throw DataBackupException("备份分块参数异常")
        }
        if (aead.plainBytes < 0 || aead.plainBytes > MAX_PLAIN_BYTES) {
            throw DataBackupException("备份明文长度异常")
        }
        val expectedChunks = chunkCount(aead.plainBytes, aead.chunkBytes)
        if (aead.totalChunks != expectedChunks ||
            aead.cipherLen != aead.plainBytes + expectedChunks.toLong() * TAG_BYTES
        ) {
            throw DataBackupException("备份分块清单不一致")
        }
        val salt = BackupContainerCodec.decodeBase64(kdf.salt)
        val nonceBase = BackupContainerCodec.decodeBase64(aead.nonceBase)
        val fileId = BackupContainerCodec.decodeBase64(aead.fileId)
        if (salt.size != SALT_BYTES || nonceBase.size != NONCE_BASE_BYTES || fileId.size != FILE_ID_BYTES) {
            throw DataBackupException("备份头参数长度异常")
        }
        val key = deriveKey(password, salt, kdf.iterations)
        val stream = ChunkedAeadInputStream(
            input = read.payload,
            key = key,
            nonceBase = nonceBase,
            fileId = fileId,
            chunkBytes = aead.chunkBytes,
            totalChunks = aead.totalChunks,
            plainBytes = aead.plainBytes,
            cipherLen = aead.cipherLen,
        )
        return OpenedBackup(header, stream, drain = { stream.drainAndVerify() })
    }

    fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun chunkCount(size: Long, chunkBytes: Int = CHUNK_BYTES): Int =
        if (size == 0L) 0 else ((size + chunkBytes - 1) / chunkBytes).toInt()

    private fun copyExact(
        input: InputStream,
        expected: Long,
        output: OutputStream,
        onProgress: (Long) -> Unit,
    ) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            ensureBackupNotCancelled()
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            total += read
            onProgress(total)
        }
        if (total != expected) {
            throw DataBackupException("待打包文件长度变化（预期 $expected，实际 $total）")
        }
        output.flush()
    }

    internal fun nonce(base: ByteArray, counter: Int): ByteArray {
        val nonce = ByteArray(12)
        System.arraycopy(base, 0, nonce, 0, 8)
        nonce[8] = (counter ushr 24).toByte()
        nonce[9] = (counter ushr 16).toByte()
        nonce[10] = (counter ushr 8).toByte()
        nonce[11] = counter.toByte()
        return nonce
    }

    internal fun aad(
        fileId: ByteArray,
        counter: Int,
        totalChunks: Int,
        plainBytes: Long,
        chunkBytes: Int,
    ): ByteArray {
        // 把长度/分块数绑进 AAD：改头截断会立刻认证失败，不能靠公开头 SHA 兜底。
        val aad = ByteArray(4 + 4 + 4 + 8 + 4 + fileId.size)
        aad[0] = (2 ushr 24).toByte()
        aad[1] = (2 ushr 16).toByte()
        aad[2] = (2 ushr 8).toByte()
        aad[3] = 2.toByte()
        aad[4] = (counter ushr 24).toByte()
        aad[5] = (counter ushr 16).toByte()
        aad[6] = (counter ushr 8).toByte()
        aad[7] = counter.toByte()
        aad[8] = (totalChunks ushr 24).toByte()
        aad[9] = (totalChunks ushr 16).toByte()
        aad[10] = (totalChunks ushr 8).toByte()
        aad[11] = totalChunks.toByte()
        for (index in 0 until 8) {
            aad[12 + index] = (plainBytes ushr (56 - index * 8)).toByte()
        }
        aad[20] = (chunkBytes ushr 24).toByte()
        aad[21] = (chunkBytes ushr 16).toByte()
        aad[22] = (chunkBytes ushr 8).toByte()
        aad[23] = chunkBytes.toByte()
        System.arraycopy(fileId, 0, aad, 24, fileId.size)
        return aad
    }
}

class OpenedBackup(
    val header: BackupContainerHeader,
    val payload: InputStream,
    private val drain: () -> Unit,
) {
    fun finish() = drain()
}

/** 只用于把测试/诊断用的字节数组擦掉，避免口令残留在堆上。 */
internal fun wipe(bytes: ByteArray) {
    Arrays.fill(bytes, 0)
}