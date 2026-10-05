package com.mine.minechat.core.repository

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals

/**
 * `message_part.type` 字面量 = **存量数据**的契约（2026-09-27，与 `ChatRoleContractTest` 同族）。
 *
 * 为什么需要：写侧落 [MessagePartType] 常量、读侧 `MessageRepositoryImpl.toPart()` 比的也是同一批常量，
 * **两侧同步**听上去很安全 —— 但它恰恰意味着**改名不会报错**：常量一改，新写入的分片用新名，
 * 库里**已有**的行仍是旧名 ⇒ 那些分片静默落进 `else -> null` 被丢弃（消息看着少一段，无异常、无日志、
 * 编译期无感）。最刺眼的一条是 `summary`：**旧版 APK 回读同一个库**时 `toPart` 没有这个分支，
 * 摘要 part 直接消失（行仍在库），用户看到的是「压缩过的历史整段不见了」。
 *
 * 真要改这些字面量，必须同时写一条把 `message_part.type` 存量行改写的 Migration，届时改本测试即为**有意**动作。
 */
class MessagePartTypeContractTest {

    @Test
    fun `常量 = 库中 type 列的存量字面量`() {
        assertEquals("thinking", MessagePartType.THINKING)
        assertEquals("tool", MessagePartType.TOOL)
        assertEquals("text", MessagePartType.TEXT)
        assertEquals("image", MessagePartType.IMAGE)
        assertEquals("document", MessagePartType.DOCUMENT)
        assertEquals("summary", MessagePartType.SUMMARY)
    }
}