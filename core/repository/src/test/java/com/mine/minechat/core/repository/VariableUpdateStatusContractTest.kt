package com.mine.minechat.core.repository

import com.mine.minechat.core.model.VariableUpdateStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * `message_variable.update_status` 的**字面量 = 枚举名**（与 `MessagePartTypeContractTest` /
 * `ChatRoleContractTest` 同族，2026-10-09）。
 *
 * 为什么需要：写侧落 `status.name`、读侧 `MappersMessageVariable.toDomain()` 比的也是同一批名字，
 * 两侧同步听上去很安全 —— 但它恰恰意味着**改名不会报错**：枚举一改，新写入的行用新名，
 * 库里**已有**的行仍是旧名 ⇒ 映射侧 `runCatching{valueOf}` 回退 `NoCommands`，把「解析失败」这类
 * **事故静默伪装成正常**（用户看到的是「这楼没更新变量」，无异常、无日志）。
 *
 * 真要改这些字面量，必须同时写一条改写 `message_variable` 存量行的迁移，届时改本测试即为**有意**动作。
 */
class VariableUpdateStatusContractTest {

    @Test
    fun `枚举名 = 库中 update_status 列的存量字面量`() {
        assertEquals("Initialized", VariableUpdateStatus.Initialized.name)
        assertEquals("Ok", VariableUpdateStatus.Ok.name)
        assertEquals("Partial", VariableUpdateStatus.Partial.name)
        assertEquals("NoCommands", VariableUpdateStatus.NoCommands.name)
        assertEquals("ParseError", VariableUpdateStatus.ParseError.name)
        assertEquals("Cleared", VariableUpdateStatus.Cleared.name)
    }

    /** 增删枚举值必须走这里 —— 新值会立刻进库（TEXT 列无约束），孤立无提示。 */
    @Test
    fun `取值个数被钉死`() {
        assertEquals(6, VariableUpdateStatus.entries.size)
    }
}