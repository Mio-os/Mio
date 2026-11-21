package com.mine.minechat.core.backup

import com.mine.minechat.core.domain.repository.DataBackupException
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
internal class ChunkedAeadOutputStream(
    private val output: OutputStream,
    private val key: SecretKeySpec,
    private val nonceBase: ByteArray,
    private val fileId: ByteArray,
    private val totalChunks: Int,
    private val plainBytes: Long,
    private val chunkBytes: Int,
) : OutputStream() {
    private val buffer = ByteArray(BackupCrypto.CHUNK_BYTES)
    private var count = 0
    private var chunkIndex = 0
    private var closed = false

    override fun write(b: Int) {
        if (count == buffer.size) flushChunk()
        buffer[count++] = b.toByte()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        var offset = off
        var remaining = len
        while (remaining > 0) {
            if (count == buffer.size) flushChunk()
            val take = minOf(remaining, buffer.size - count)
            System.arraycopy(b, offset, buffer, count, take)
            count += take
            offset += take
            remaining -= take
        }
    }

    override fun flush() {
        // 不在这里切块：1 MiB 块是认证边界，必须由 finish 或写满触发。
        output.flush()
    }

    override fun close() {
        if (!closed) {
            finish()
            closed = true
        }
    }

    fun finish() {
        if (closed) return
        if (count > 0) flushChunk()
        if (chunkIndex != totalChunks) {
            throw DataBackupException("加密分块数不一致（预期 $totalChunks，实际 $chunkIndex）")
        }
        output.flush()
        closed = true
    }

    private fun flushChunk() {
        if (count == 0) return
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, BackupCrypto.nonce(nonceBase, chunkIndex)))
        cipher.updateAAD(BackupCrypto.aad(fileId, chunkIndex, totalChunks, plainBytes, chunkBytes))
        val encrypted = cipher.doFinal(buffer, 0, count)
        output.write(encrypted)
        chunkIndex++
        count = 0
    }
}

internal class ChunkedAeadInputStream(
    private val input: InputStream,
    private val key: SecretKeySpec,
    private val nonceBase: ByteArray,
    private val fileId: ByteArray,
    private val chunkBytes: Int,
    private val totalChunks: Int,
    private val plainBytes: Long,
    private val cipherLen: Long,
) : InputStream() {
    private val plainBuffer = ByteArray(chunkBytes)
    private var plainPos = 0
    private var plainLimit = 0
    private var chunkIndex = 0
    private var cipherRead = 0L
    private var drained = false

    override fun read(): Int {
        if (!ensure()) return -1
        return plainBuffer[plainPos++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!ensure()) return -1
        val take = minOf(len, plainLimit - plainPos)
        System.arraycopy(plainBuffer, plainPos, b, off, take)
        plainPos += take
        return take
    }

    override fun close() {
        // 底层 SAF 流由调用方关闭；这里只把密文排干，确保尾部 tag 被验证。
        drainAndVerify()
    }

    private fun ensure(): Boolean {
        // 不在这里响应取消：inspect 预览也走该流，取消位可能来自上一次已取消的导出。
        if (plainPos < plainLimit) return true
        if (chunkIndex >= totalChunks) return false
        val offset = chunkIndex.toLong() * chunkBytes
        val remainingPlain = plainBytes - offset
        val expectedPlain = minOf(chunkBytes.toLong(), remainingPlain).toInt()
        if (expectedPlain <= 0) return false
        val expectedCipher = expectedPlain + BackupCrypto.TAG_BYTES
        if (cipherRead + expectedCipher > cipherLen) {
            throw DataBackupException("备份密文长度异常")
        }
        val cipherBytes = ByteArray(expectedCipher)
        readFully(input, cipherBytes)
        cipherRead += expectedCipher
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, BackupCrypto.nonce(nonceBase, chunkIndex)))
        cipher.updateAAD(BackupCrypto.aad(fileId, chunkIndex, totalChunks, plainBytes, chunkBytes))
        val plain = try {
            cipher.doFinal(cipherBytes)
        } catch (e: AEADBadTagException) {
            throw DataBackupException("口令错误或备份损坏（认证失败）", e)
        }
        if (plain.size != expectedPlain) {
            throw DataBackupException("备份分块长度异常")
        }
        System.arraycopy(plain, 0, plainBuffer, 0, plain.size)
        plainPos = 0
        plainLimit = plain.size
        chunkIndex++
        return true
    }

    fun drainAndVerify() {
        if (drained) return
        val scratch = ByteArray(32 * 1024)
        while (read(scratch) >= 0) {
            // 继续读，直到所有分块解密并验证。
        }
        if (chunkIndex != totalChunks || cipherRead != cipherLen) {
            throw DataBackupException("备份被截断（分块未读满）")
        }
        val extra = input.read()
        if (extra != -1) throw DataBackupException("备份尾部存在多余数据")
        drained = true
    }

    private fun readFully(source: InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = source.read(target, offset, target.size - offset)
            if (read < 0) throw DataBackupException("备份文件被截断")
            offset += read
        }
    }
}

