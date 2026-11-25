package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginRuntimeEventTypes
import com.mine.mio.core.model.RunOutputArtifact
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PluginOutputTimeoutTest {
    @Test
    fun `media output gets upload time while text and other events keep normal timeout`() = runTest {
        val timeouts = mutableListOf<Long>()
        val engine = object : PluginJsEngine {
            override suspend fun execute(script: String, scriptName: String, bridges: Map<String, PluginBridge>,
                preamble: String?, entryExpression: String, timeoutMs: Long): String? {
                timeouts += timeoutMs
                return null
            }
            override suspend fun precheck(script: String, pluginId: String, requiredFunctions: List<Pair<String, Boolean>>) = Unit
        }
        val folder = Files.createTempDirectory("plugin-output-timeout").toFile()
        val stage = File(folder, "stage").apply { mkdirs() }
        File(stage, "manifest.json").writeText("""
            {"id":"output_probe","name":"Output","version":"1.0","permissions":["runtime"],
             "runtime":{"onEvent":"on_event","events":["output.ready","turn.ended"]}}
        """.trimIndent())
        File(stage, "main.js").writeText("function on_event(ev) {}")
        val manager = PluginManager(File(folder, "plugins"), jsEngine = engine)
        manager.installFrom(stage, emptySet())
        val bridge = PluginRuntimeBridge(manager, backgroundScope)
        bridge.dispatchEvent("output_probe", PluginRuntimeEvent(PluginRuntimeEventTypes.OUTPUT_READY, text = "batch"))
        bridge.dispatchEvent("output_probe", PluginRuntimeEvent(PluginRuntimeEventTypes.OUTPUT_READY,
            artifacts = listOf(RunOutputArtifact("video", "video://one", "generate_video"))))
        bridge.dispatchEvent("output_probe", PluginRuntimeEvent(PluginRuntimeEventTypes.TURN_ENDED))
        assertEquals(listOf(35_000L, 300_000L, 35_000L), timeouts)
    }
}
