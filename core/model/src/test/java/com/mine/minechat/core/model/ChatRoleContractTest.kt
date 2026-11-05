package com.mine.minechat.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

// ChatRole 枚举名 = message.role 列存量数据的字面量契约：改名会让存量行静默失配，只有钉死值才能防住
// 真要改名必须同时写存量行改写的 Migration，届时改本测试即为有意动作
class ChatRoleContractTest {

    @Test
    fun `枚举名 = 库中 role 列的存量字面量`() {
        assertEquals("User", ChatRole.User.name)
        assertEquals("Assistant", ChatRole.Assistant.name)
    }
}