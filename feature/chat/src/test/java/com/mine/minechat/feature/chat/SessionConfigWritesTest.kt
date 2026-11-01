package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.SessionConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/**
 * 会话快照写入尺子（压缩 / 采样）：
 * 同值判据与写回基座一律只认传入的那一份 config；助手出厂值不参与。
 * 思考已下沉为模型资源属性，不再有会话写入尺子。
 */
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
    fun `采样按快照写入且只动这两键`() {
        val session = SessionConfig(temperature = 1.0f, topP = 1.0f)

        val next = session.withSampling(0.6f, 0.9f)

        assertEquals(0.6f, next.temperature)
        assertEquals(0.9f, next.topP)
    }

    @Test
    fun `采样同值原实例返回而关闭是显式值`() {
        val off = SessionConfig()
        assertSame(off, off.withSampling(null, null), "两值都关着且仍传 null ⇒ 零变化")

        val on = SessionConfig(temperature = 0.7f, topP = 0.9f)
        val closed = on.withSampling(null, null)
        assertEquals(null, closed.temperature)
        assertEquals(null, closed.topP)
    }

    @Test
    fun `压缩模型同值原实例返回_空串是解绑`() {
        val session = SessionConfig(compressModelId = "m1")
        assertSame(session, session.withCompressModel("m1"))
        assertEquals("", session.withCompressModel("").compressModelId)
    }
}
