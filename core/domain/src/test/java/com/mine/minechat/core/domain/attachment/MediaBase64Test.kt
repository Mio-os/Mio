package com.mine.minechat.core.domain.attachment

import java.io.ByteArrayOutputStream
import java.util.Base64
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Test

class MediaBase64Test {
    @Test
    fun roundTripsAcrossBufferBoundariesAndFinishesPadding() {
        for (size in listOf(0, 1, 2, 8191, 8192, 8193, 65537)) {
            val bytes = ByteArray(size) { (it * 31).toByte() }
            val destination = ByteArrayOutputStream()
            writeMediaBase64(bytes.inputStream(), destination)
            assertArrayEquals(bytes, Base64.getDecoder().decode(destination.toByteArray()))
        }
    }
}
