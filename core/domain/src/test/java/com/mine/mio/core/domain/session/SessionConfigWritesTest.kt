package com.mine.mio.core.domain.session

import com.mine.mio.core.model.SessionConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

// 会话快照写入尺子单测（压缩 / 采样）：同值判据与写回基座只认传入的那一份 config。
class SessionConfigWritesTest {

    @Test
    fun `压缩两值等于助手出厂值但不同于快照时照写`() {
        val session = SessionConfig(compressRatio = 12, compressKeepPercent = 50)

        val next = session.withCompressParams(8, 30)

        assertEquals(8, next.compressRatio)
        assertEquals(30, next.compressKeepPercent)
    }

    @Test
    fun `压缩只改一项时另一项保留`() {
        val session = SessionConfig(compressRatio = 12, compressKeepPercent = 50)

        val next = session.withCompressParams(8, 50)

        assertEquals(8, next.compressRatio)
        assertEquals(50, next.compressKeepPercent)
    }

    @Test
    fun `压缩两值都与快照相同则原样返回同一实例`() {
        val session = SessionConfig(compressRatio = 8, compressKeepPercent = 30)

        assertSame(session, session.withCompressParams(8, 30))
    }

    @Test
    fun `压缩模型同值原实例返回_空串是解绑`() {
        val session = SessionConfig(compressModelId = "m1")
        assertSame(session, session.withCompressModel("m1"))
        assertEquals("", session.withCompressModel("").compressModelId)
    }

    @Test
    fun `压缩方式与各项比例写入守同值判据并归一旧零触发档`() {
        val legacy = SessionConfig(compressPrecompact = true, compressTriggerPercent = 0)
        val switched = legacy.withCompressPrecompact(false)
        assertEquals(false, switched.compressPrecompact)
        assertEquals(com.mine.mio.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT, switched.compressTriggerPercent)
        assertSame(switched, switched.withCompressPrecompact(false))
        assertEquals(85, switched.withCompressTrigger(85).compressTriggerPercent)
        assertEquals(35, switched.withCompressKeep(35).compressKeepPercent)
        assertEquals(20, switched.withCompressRatio(20).compressRatio)
    }
}
