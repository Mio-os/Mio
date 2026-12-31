package com.mine.mio.feature.tools.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 插件 UI 沙箱虚拟域防碰撞单测：确保仅标点差异的 pluginId 绝不落入同一 Origin，且始终符合 RFC 1123 主机名规范。
class PluginUiSandboxBodyTest {

    @Test
    fun `pluginSandboxHost separates visually similar plugin IDs with deterministic SHA-256 suffix`() {
        val hDot = pluginSandboxHost("foo.bar")
        val hUnderscore = pluginSandboxHost("foo_bar")
        val hDash = pluginSandboxHost("foo-bar")

        // 反例：标点清洗后主体相同，但必须因哈希后缀严格区分 Origin，杜绝跨插件 localStorage / bridge 碰撞
        assertNotEquals(hDot, hUnderscore)
        assertNotEquals(hDot, hDash)
        assertNotEquals(hUnderscore, hDash)

        // 正例：同一 pluginId 幂等稳定
        assertEquals(hDot, pluginSandboxHost("foo.bar"))
        assertEquals(hUnderscore, pluginSandboxHost("foo_bar"))

        // 正例：极端长 ID 或纯符号 ID 仍满足合法 DNS 标签（<= 63 字符、仅小写字母数字与短横线）
        val longHost = pluginSandboxHost("a".repeat(120) + "_end")
        val symbolHost = pluginSandboxHost("...")
        for (host in listOf(hDot, hUnderscore, hDash, longHost, symbolHost)) {
            assertTrue(host.endsWith(".mio.local"), "unexpected host suffix: $host")
            val label = host.removeSuffix(".mio.local")
            assertTrue(label.length <= 63, "DNS label exceeds 63 chars: $label (${label.length})")
            assertTrue(Regex("^plugin-[a-z0-9-]+-[0-9a-f]{8}$").matches(label), "invalid sandbox host label: $label")
        }
    }
}
