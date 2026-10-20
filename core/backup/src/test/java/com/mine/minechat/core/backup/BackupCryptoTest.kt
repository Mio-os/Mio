package com.mine.minechat.core.backup

import com.mine.minechat.core.domain.repository.DataBackupException
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64

class BackupCryptoTest {

    @Test
    fun encryptedRoundTrip() {
        val data = ByteArray(4096) { (it * 31).toByte() }
        assertArrayEquals(data, roundTrip(data, "correct horse battery staple"))
    }

    @Test
    fun emptyEncryptedRoundTrip() {
        assertArrayEquals(ByteArray(0), roundTrip(ByteArray(0), "passphrase"))
    }

    @Test
    fun plainRoundTrip() {
        val data = "hello minechat".toByteArray()
        assertArrayEquals(data, roundTrip(data, null))
    }

    @Test
    fun wrongPassphraseFails() {
        val container = encrypt(ByteArray(1024) { it.toByte() }, "right")
        val opened = BackupCrypto.open(ByteArrayInputStream(container), "wrong")
        assertFailsWith { opened.payload.readBytes() }
    }

    @Test
    fun tamperedCiphertextFails() {
        val container = encrypt(ByteArray(1024) { it.toByte() }, "pass")
        val headerLen = ByteBuffer.wrap(container, 11, 4).int
        val payloadOffset = 6 + 4 + 1 + 4 + headerLen + 32
        container[payloadOffset + 2] = (container[payloadOffset + 2].toInt() xor 0x01).toByte()
        val opened = BackupCrypto.open(ByteArrayInputStream(container), "pass")
        assertFailsWith { opened.payload.readBytes() }
    }

    @Test
    fun trailingGarbageFailsOnFinish() {
        val container = encrypt(ByteArray(64) { it.toByte() }, "pass")
        val opened = BackupCrypto.open(ByteArrayInputStream(container + byteArrayOf(0)), "pass")
        opened.payload.readBytes()
        assertFailsWith { opened.finish() }
    }

    @Test
    fun inconsistentChunkHeaderRejectedBeforeDecrypt() {
        val header = BackupContainerHeader(
            formatVersion = 2,
            encrypted = true,
            kdf = BackupKdf(
                salt = Base64.getEncoder().encodeToString(ByteArray(16)),
                iterations = 600_000,
            ),
            aead = BackupAead(
                chunkBytes = 1024,
                totalChunks = 2,
                plainBytes = 1,
                cipherLen = 1 + 32,
                nonceBase = Base64.getEncoder().encodeToString(ByteArray(8)),
                fileId = Base64.getEncoder().encodeToString(ByteArray(16)),
            ),
        )
        val out = ByteArrayOutputStream()
        BackupContainerCodec.writeHeader(out, header)
        val error = assertFailsWith {
            BackupCrypto.open(ByteArrayInputStream(out.toByteArray()), "pass")
        }
        assertTrue(error.message!!.contains("分块清单"))
    }

    @Test
    fun peekOnlyReadsHeader() {
        val container = encrypt(ByteArray(32) { it.toByte() }, "pass")
        val peeked = BackupCrypto.peek(ByteArrayInputStream(container))
        assertTrue(peeked.encrypted)
        assertEquals(2, peeked.formatVersion)
    }

    @Test
    fun inputSizeMismatchFails() {
        val out = ByteArrayOutputStream()
        assertFailsWith {
            BackupCrypto.write(
                input = ByteArrayInputStream(byteArrayOf(1, 2, 3)),
                inputSize = 4,
                output = out,
                passphrase = "",
                onProgress = {},
            )
        }
    }

    private fun encrypt(data: ByteArray, passphrase: String): ByteArray {
        val out = ByteArrayOutputStream()
        BackupCrypto.write(
            input = ByteArrayInputStream(data),
            inputSize = data.size.toLong(),
            output = out,
            passphrase = passphrase,
            onProgress = {},
        )
        return out.toByteArray()
    }

    private fun assertFailsWith(block: () -> Unit): DataBackupException {
        try {
            block()
        } catch (e: DataBackupException) {
            return e
        }
        throw AssertionError("Expected DataBackupException")
    }

    private fun roundTrip(data: ByteArray, passphrase: String?): ByteArray {
        val out = ByteArrayOutputStream()
        BackupCrypto.write(
            input = ByteArrayInputStream(data),
            inputSize = data.size.toLong(),
            output = out,
            passphrase = passphrase ?: "",
            onProgress = {},
        )
        val opened = BackupCrypto.open(ByteArrayInputStream(out.toByteArray()), passphrase)
        val decoded = opened.payload.readBytes()
        opened.finish()
        return decoded
    }
}