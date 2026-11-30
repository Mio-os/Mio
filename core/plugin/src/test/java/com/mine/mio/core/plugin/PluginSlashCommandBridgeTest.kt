package com.mine.mio.core.plugin

import com.mine.mio.core.domain.command.SlashCommandContext
import com.mine.mio.core.domain.command.SlashCommandRegistry
import com.mine.mio.core.domain.command.SlashCommandResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PluginSlashCommandBridgeTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `enabling and disabling plugin hot-syncs commands and supports Reply and ExpandPrompt`() = runBlocking {
        val engine = NodeJsSandboxEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pluginsDir = File(tempDir, "plugins").apply { mkdirs() }
            val stagingDir = File(tempDir, "staging").apply { mkdirs() }
            File(stagingDir, "manifest.json").writeText(
                """
                {
                  "id": "p_cmd_bridge",
                  "name": "CmdBridge",
                  "version": "1.0.0",
                  "commands": [
                    { "name": "ping", "description": "健康探测", "handler": "cmd_ping" },
                    { "name": "expand_me", "description": "展开提示词", "handler": "cmd_expand" }
                  ]
                }
                """.trimIndent(),
            )
            File(stagingDir, "main.js").writeText(
                """
                function cmd_ping(ctx) {
                  return "pong:" + ctx.args + ":" + ctx.sessionId;
                }
                function cmd_expand(ctx) {
                  return JSON.stringify({
                    action: "expand",
                    prompt: "请处理任务：" + ctx.args,
                    additions: ["来自插件的附加规范"]
                  });
                }
                """.trimIndent(),
            )

            val manager = PluginManager(pluginsDir = pluginsDir, jsEngine = engine)
            manager.installFrom(stagingDir, emptySet(), removeSource = false)
            manager.setEnabled("p_cmd_bridge", true)

            val registry = SlashCommandRegistry()
            val bridge = PluginSlashCommandBridge(manager, registry, scope)
            try {
                // 1. 启用态已热注册
                val ping = registry.resolve("ping")
                assertNotNull(ping)
                val pingRes = ping!!.execute(SlashCommandContext(sessionId = "s-9", args = "ok"))
                assertEquals(SlashCommandResult.Reply("pong:ok:s-9"), pingRes)

                // 2. 支持结构化 ExpandPrompt 返回
                val expand = registry.resolve("expand_me")
                assertNotNull(expand)
                val expandRes = expand!!.execute(SlashCommandContext(sessionId = "s-9", args = "重构"))
                assertEquals(
                    SlashCommandResult.ExpandPrompt(
                        inputText = "请处理任务：重构",
                        promptAdditions = listOf("来自插件的附加规范"),
                    ),
                    expandRes,
                )

                // 3. 停用后立即热注销，重新启用恢复
                manager.setEnabled("p_cmd_bridge", false)
                bridge.syncNow()
                assertNull(registry.resolve("ping"))
                assertNull(registry.resolve("expand_me"))

                manager.setEnabled("p_cmd_bridge", true)
                bridge.syncNow()
                assertNotNull(registry.resolve("ping"))
            } finally {
                bridge.close()
            }
        } finally {
            scope.cancel()
            engine.close()
        }
    }
}
