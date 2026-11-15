package com.mine.minechat.core.domain.attachment

import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64

/** Writes bare Base64 and leaves ownership of both streams with the caller. */
fun writeMediaBase64(input: InputStream, output: OutputStream) {
    val destination = object : FilterOutputStream(output) {
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            out.write(bytes, offset, length)
        }

        override fun close() = out.flush()
    }
    Base64.getEncoder().wrap(destination).use { encoded -> input.copyTo(encoded) }
}
