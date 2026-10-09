package com.mine.minechat.core.domain.variable

import org.junit.jupiter.api.Assertions.assertEquals

/**
 * 变量引擎测试的共享断言（三个测试类分文件是为了守「单 `.kt` 300 行」硬门，
 * 与 `PresetTestSupport.kt` 同款做法）。
 */

internal fun applyVariables(previous: String?, body: String): VariableEngine.Result =
    VariableEngine.apply(previous, body)

/** 断言执行后的快照文本（顺带把拒绝原因带进失败消息，断言挂了能直接看出为什么）。 */
internal fun assertVariableDocument(expected: String, previous: String?, body: String) {
    val result = applyVariables(previous, body)
    assertEquals(expected, result.statData, "拒绝原因=${result.rejections}")
}