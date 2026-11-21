package com.mine.minechat.core.plugin

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

// M0 沙箱逃逸攻防（方案 D8 第一层 + D3 硬前提）：
// 无守卫逃逸必须可达（守卫必要性的活体证明）；守卫在场时四条逃逸路径全部被拦。
class PluginSandboxEscapeTest {

    // ⚠ 本例是「危险演示」：证明不设防时 JVM 类路径对 JS 全暴露——它是守卫必要性的证据，不是能力展示。
    @Test
    fun `无守卫时 Java 互操作可达——守卫必要性证明`() {
        val leaked = UnguardedRhino().execute("""java.lang.System.getProperty("java.vm.name");""")
        assertNotNull(leaked, "裸 Rhino 下 JS 直取系统属性成功 = JVM 全暴露（离事故只差一行 Runtime.exec）")
    }

    @Test
    fun `守卫在场时 java 直取被拦`() {
        val e = assertFailsWith<PluginSandboxException> {
            PluginSandbox().execute("""java.lang.System.getProperty("java.vm.name");""")
        }
        assertTrue(e.message!!.isNotEmpty(), "ClassShutter 全拒：java.* 直取被拦")
    }

    @Test
    fun `Packages 绕路被拦`() {
        assertFailsWith<PluginSandboxException> {
            PluginSandbox().execute(
                """
                var s = Packages.java.lang.System;
                s.getProperty("java.vm.name");
                """.trimIndent(),
            )
        }
    }

    @Test
    fun `Class 的 forName 绕路被拦`() {
        assertFailsWith<PluginSandboxException> {
            PluginSandbox().execute(
                """
                var c = java.lang.Class.forName("java.lang.Runtime");
                c.getMethod("getRuntime").invoke(null);
                """.trimIndent(),
            )
        }
    }

    @Test
    fun `反射伪装绕路被拦`() {
        assertFailsWith<PluginSandboxException> {
            PluginSandbox().execute(
                """
                var thread = java.lang.Thread.currentThread();
                thread.getClass().getName();
                """.trimIndent(),
            )
        }
    }
}
