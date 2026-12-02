package com.mine.mio.core.tools

import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WorkEnvShellPrivilegePolicyTest {

    private val registry = ToolPolicyRegistry.withBuiltins()
    private val shellTool = ToolDefinition(
        name = "workenv_shell",
        access = ToolAccess.SHELL,
        description = "shell",
        inputSchema = buildJsonObject {},
        source = ToolSource.LOCAL,
        approval = ToolApprovalPolicy.ASK,
    )

    @Test
    fun `root 与 adb 只读命令在 PLAN 档放行，写入命令被拒且带特权风险提示`() {
        val readEval = registry.evaluate(
            mode = SessionPermission.PLAN,
            tool = shellTool,
            arguments = buildJsonObject {
                put("command", "id")
                put("target", "root")
            },
            rememberedPrefixes = emptySet(),
        )
        assertEquals(ToolAdmission.ALLOW, readEval?.admission)

        val writeEval = registry.evaluate(
            mode = SessionPermission.PLAN,
            tool = shellTool,
            arguments = buildJsonObject {
                put("command", "pm disable-user com.example.app")
                put("target", "adb")
            },
            rememberedPrefixes = emptySet(),
        )
        assertEquals(ToolAdmission.DENY, writeEval?.admission)
        assertTrue(writeEval?.riskWarning?.contains("ADB") == true)
    }

    @Test
    fun `特权轨记住前缀与普通原生前缀隔离`() {
        val args = buildJsonObject {
            put("command", "mkdir /data/local/tmp/mio_demo")
            put("target", "root")
        }
        val first = registry.evaluate(
            mode = SessionPermission.GUARDED,
            tool = shellTool,
            arguments = args,
            rememberedPrefixes = setOf("mkdir"),
        )
        assertEquals(ToolAdmission.ASK, first?.admission)
        assertNotNull(first?.rememberOption)
        assertTrue(first?.rememberOption?.pattern?.startsWith("root:") == true)
        assertTrue(first?.riskWarning?.contains("Root") == true)

        val second = registry.evaluate(
            mode = SessionPermission.GUARDED,
            tool = shellTool,
            arguments = args,
            rememberedPrefixes = setOf(first!!.rememberOption!!.pattern),
        )
        assertEquals(ToolAdmission.ALLOW, second?.admission)
    }
}
