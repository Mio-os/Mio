package com.mine.minechat.core.domain.repository

interface ReplyImageRepository {
    // Atomically reserve the automation attempt and return the committed reply text.
    suspend fun claim(sessionId: String, replyId: String): String?

    // Append to the original reply. False if it disappeared or already has the artifact.
    suspend fun attach(sessionId: String, replyId: String, bytes: ByteArray): Boolean
}
