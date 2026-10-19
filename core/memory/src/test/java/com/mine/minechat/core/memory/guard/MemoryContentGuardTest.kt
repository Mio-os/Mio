package com.mine.minechat.core.memory.guard

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** 内容护栏单测（方案 §4.1）：校验码验证防误杀普通数字串。 */
class MemoryContentGuardTest {

    @Test
    fun `合法中国身份证被拦截`() {
        assertEquals("an ID number", findForbiddenMemoryContent("我的证件是 11010519491231002X"))
    }

    @Test
    fun `校验码不对的十八位数字串不误杀`() {
        // 同一形状但末位校验码错误（期望 X，实际 1）——普通数字串直通
        assertNull(findForbiddenMemoryContent("订单号 110105194912310021 好了"))
    }

    @Test
    fun `SSN 被拦截`() {
        assertEquals("a social security number", findForbiddenMemoryContent("ssn: 078-05-1120"))
    }

    @Test
    fun `Luhn 合法的银行卡被拦截`() {
        assertEquals("a bank card number", findForbiddenMemoryContent("卡号 4111111111111111"))
    }

    @Test
    fun `带空格的合法卡号也被拦截`() {
        assertNotNull(findForbiddenMemoryContent("卡号 4111 1111 1111 1111"))
    }

    @Test
    fun `Luhn 不合法的长数字串不误杀`() {
        assertNull(findForbiddenMemoryContent("流水号 4111111111111112"))
    }

    @Test
    fun `十一位手机号不误杀`() {
        assertNull(findForbiddenMemoryContent("手机 13812345678"))
    }

    @Test
    fun `干净文本直通`() {
        assertNull(findForbiddenMemoryContent("用户喜欢早上跑步，公司在深圳南山区"))
    }
}
