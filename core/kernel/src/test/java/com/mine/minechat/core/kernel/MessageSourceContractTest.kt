package com.mine.minechat.core.kernel

import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.MessageSource
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// RunSource ↔ MessageSource 镜像契约：双向一一对应（换算 = RunSource.name.lowercase()），改名即红。
class MessageSourceContractTest {

    private val messageSources = setOf(
        MessageSource.USER, MessageSource.SCHEDULE, MessageSource.GOAL,
        MessageSource.SUBAGENT, MessageSource.JOB, MessageSource.EXTERNAL,
        MessageSource.MEMORY,
    )

    @Test
    fun `每个 RunSource 的枚举名小写都是合法 MessageSource 字面量`() {
        for (source in RunSource.values()) {
            assertTrue(
                source.name.lowercase() in messageSources,
                "RunSource.${source.name} 落库字面量「${source.name.lowercase()}」没有对应的 MessageSource 常量",
            )
        }
    }

    @Test
    fun `每个 MessageSource 常量都有 RunSource 来源`() {
        for (literal in messageSources) {
            assertTrue(
                RunSource.values().any { it.name.lowercase() == literal },
                "MessageSource「$literal」没有对应的 RunSource——死字面量或换算链断了",
            )
        }
    }
}
