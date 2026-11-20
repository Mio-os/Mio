package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.workspace.ChangeAnchor
import com.mine.minechat.core.model.*
import com.mine.minechat.core.workenv.WorkEnvEngine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.reflect.Proxy

class TrackedFileToolsTest {
    @TempDir lateinit var temp: File
    private inline fun <reified T> only(method: String, crossinline get: () -> Any): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, called, _ ->
            require(called.name == method) { called.name }
            get()
        } as T

    @Test fun realToolsHonorMountAndReplyOwnershipAcrossChangesOfBinding() = runBlocking {
        val ext = File(temp, "external").apply { mkdirs() }
        val skills = File(temp, "skills").apply { mkdirs() }
        val engine = WorkEnvEngine(File(temp, "workenv"), temp, { "test" }, { true }, { ext }, skills)
        val a = engine.store.create("A"); val b = engine.store.create("B")
        engine.store.setExtension(a.id, WorkEnvExtension(global = true))
        val assistant = Assistant("assistant","助手","","model")
        var config = SessionConfig.of(assistant).copy(workenvId = a.id)
        val sessions = only<SessionRepository>("getById") { ChatSession("s","",assistant.id,config = config) }
        val selection = ChatSelection(only<SelectionStore>("startupSnapshot") { StartupSnapshot() }, sessions)
        val ctx = WorkEnvToolContext(engine, selection, only<AssistantRepository>("getById") { assistant }, sessions)
        suspend fun invoke(tool: Tool, vararg data: Pair<String,String>, reply: String = "r"): String {
            val args = buildJsonObject { data.forEach { (k,v) -> put(k,v) } }
            return tool.invoke(args, ToolCallContext(tool, tool.definition.name, args,"s",reply,userMessageId = "u")).text
        }
        val write = WorkEnvWriteFileTool(ctx); val edit = WorkEnvEditFileTool(ctx)
        val move = WorkEnvMoveFileTool(ctx); val delete = WorkEnvDeleteFileTool(ctx)
        val rootA = requireNotNull(engine.rootFor(a.id))
        File(rootA,"old").writeText("base"); File(rootA,"gone").writeText("remove")
        invoke(edit, "path" to "old", "old_text" to "base", "new_text" to "edited")
        invoke(move, "source" to "old", "destination" to "renamed")
        invoke(delete,"path" to "gone")
        invoke(write,"path" to "new", "content" to "created")
        assertTrue(invoke(write,"path" to "/ext/external", "content" to "outside").contains("不支持撤回"))
        assertTrue(invoke(write,"path" to "/skills/other", "content" to "skill").contains("不支持撤回"))
        val card = engine.changes.cards(ChangeAnchor("s","r")).single()
        assertEquals(setOf("new","renamed","gone"),card.files.map { it.path }.toSet())
        config = config.copy(workenvId = "")
        assertTrue(invoke(write,"path" to "after-unbind","content" to "x",reply = "r2").contains("未绑定"))
        config = config.copy(workenvId = b.id)
        invoke(write,"path" to "renamed","content" to "B",reply = "r2")
        assertNull(engine.changes.undo(card.ref))
        assertEquals("base",File(rootA,"old").readText()); assertEquals("remove",File(rootA,"gone").readText())
        assertFalse(File(rootA,"renamed").exists()); assertFalse(File(rootA,"new").exists())
        assertEquals("B",File(engine.rootFor(b.id),"renamed").readText())
        assertEquals("outside",File(ext,"external").readText()); assertEquals("skill",File(skills,"other").readText())
    }
}
