package com.mine.minechat.feature.chat.composer

import org.junit.Assert.assertEquals
import org.junit.Test

class ConfigBoxBindingRowsTest {
    @Test
    fun `workspace path keeps root and first level and abbreviates deeper directories`() {
        assertEquals("/", compactWorkspacePath("/"))
        assertEquals("/testwork", compactWorkspacePath("/testwork"))
        assertEquals(".../dir", compactWorkspacePath("/work/dir"))
        assertEquals(".../dir", compactWorkspacePath("/root/mine/work/dir"))
    }
}
