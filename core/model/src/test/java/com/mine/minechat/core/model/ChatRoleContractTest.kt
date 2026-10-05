package com.mine.minechat.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * `ChatRole` 枚举名 = `message.role` 列**存量数据**的字面量契约（2026-09-26 性能债务 #15）。
 *
 * 为什么需要这条测试：写侧落的是 `ChatRole.User.name`、读侧（主页统计 `role = :userRole` 过滤）传的是
 * 同一个表达式，**两侧同步**听上去很安全 —— 但它恰恰意味着**改名不会报错**：枚举一改，新写入的行用新名，
 * 而库里**已有**的行仍是旧名 ⇒ 统计对历史数据静默归零、无异常、无日志、编译期无感。
 * 换言之绑定参数消灭了「SQL 里写错字面量」这条路径，消灭不了「枚举改名」这条 —— 只有把值钉死才能。
 *
 * 真要改这两个名字，必须同时写一条把 `message.role` 存量行改写的 Migration，届时改本测试即为**有意**动作。
 */
class ChatRoleContractTest {

    @Test
    fun `枚举名 = 库中 role 列的存量字面量`() {
        assertEquals("User", ChatRole.User.name)
        assertEquals("Assistant", ChatRole.Assistant.name)
    }
}