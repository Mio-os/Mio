package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.QuestionBus
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import org.junit.jupiter.api.io.TempDir

// ask_user_question + present 契约单测（#72 M4）：提问挂起等作答/参数校验；交付路径三形态与可读错误。
class InteractionToolsTest {

    // —— ask_user_question ——

    private class FakeBus : QuestionBus {
        val asked = mutableListOf<PendingQuestion>()
        var reply: (PendingQuestion) -> String = { "A 方案" }
        override val pending: StateFlow<List<PendingQuestion>> = MutableStateFlow(emptyList())
        override suspend fun ask(question: PendingQuestion): String {
            asked += question
            return reply(question)
        }
        override fun answer(rootSessionId: String, questionId: String, answer: String) = Unit
    }

    private fun ctx(tool: com.mine.mio.core.domain.tool.Tool) = ToolCallContext(
        tool = tool,
        name = tool.definition.name,
        arguments = JsonObject(emptyMap()),
        sessionId = "s1",
    )

    @Test
    fun `提问挂起等作答并回填答案`() = runBlocking {
        val bus = FakeBus()
        val tool = AskUserTool(bus)
        val out = tool.invoke(
            buildJsonObject {
                put("question", "用哪种格式？")
                put("options", kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("JSON"))
                    add(kotlinx.serialization.json.JsonPrimitive("CSV"))
                })
            },
            ctx(tool),
        )
        assertEquals("用户回答：A 方案", out.text)
        assertEquals("用哪种格式？", bus.asked.single().question)
        assertEquals(listOf("JSON", "CSV"), bus.asked.single().options.map { it.label })
    }

    @Test
    fun `questions 数组多题逐卡作答`() = runBlocking {
        val bus = FakeBus()
        val tool = AskUserTool(bus)
        val out = tool.invoke(
            buildJsonObject {
                put(
                    "questions",
                    kotlinx.serialization.json.buildJsonArray {
                        add(
                            kotlinx.serialization.json.buildJsonObject {
                                put("question", "用哪种格式？")
                                put("header", "格式")
                                put(
                                    "options",
                                    kotlinx.serialization.json.buildJsonArray {
                                        add(kotlinx.serialization.json.JsonPrimitive("JSON"))
                                        add(kotlinx.serialization.json.JsonPrimitive("CSV"))
                                    },
                                )
                            },
                        )
                        add(
                            kotlinx.serialization.json.buildJsonObject {
                                put("question", "要不要表头？")
                                put(
                                    "options",
                                    kotlinx.serialization.json.buildJsonArray {
                                        add(kotlinx.serialization.json.JsonPrimitive("要"))
                                    },
                                )
                                put("multi_select", true)
                            },
                        )
                    },
                )
            },
            ctx(tool),
        )
        assertEquals(2, bus.asked.size)
        assertEquals("格式", bus.asked[0].header)
        assertEquals(true, bus.asked[1].multiSelect)
        assertTrue("「格式」用户回答：A 方案" in out.text && "「第 2 题」用户回答：A 方案" in out.text, out.text)
    }

    @Test
    fun `富选项对象解析出说明`() = runBlocking {
        val bus = FakeBus()
        val tool = AskUserTool(bus)
        val questionSchema = tool.definition.inputSchema.getValue("properties").jsonObject
            .getValue("questions").jsonObject.getValue("items").jsonObject
        val optionSchema = questionSchema.getValue("properties").jsonObject
            .getValue("options").jsonObject.getValue("items").jsonObject
        val variants = optionSchema.getValue("anyOf").jsonArray.map { it.jsonObject }
        assertEquals(setOf("string", "object"), variants.map { it.getValue("type").jsonPrimitive.content }.toSet())
        val objectSchema = variants.single { it.getValue("type").jsonPrimitive.content == "object" }
        assertEquals(listOf("label"), objectSchema.getValue("required").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(setOf("label", "description"), objectSchema.getValue("properties").jsonObject.keys)
        tool.invoke(
            buildJsonObject {
                put(
                    "questions",
                    kotlinx.serialization.json.buildJsonArray {
                        add(
                            kotlinx.serialization.json.buildJsonObject {
                                put("question", "选哪个？")
                                put(
                                    "options",
                                    kotlinx.serialization.json.buildJsonArray {
                                        add(
                                            kotlinx.serialization.json.buildJsonObject {
                                                put("label", "A")
                                                put("description", "方案 A 说明")
                                            },
                                        )
                                        add(kotlinx.serialization.json.JsonPrimitive("B"))
                                    },
                                )
                            },
                        )
                    },
                )
            },
            ctx(tool),
        )
        val options = bus.asked.single().options
        assertEquals(2, options.size)
        assertEquals("A", options[0].label)
        assertEquals("方案 A 说明", options[0].description)
        assertEquals(null, options[1].description)
    }

    @Test
    fun `空问题空选项超限可读拒绝`() = runBlocking {
        val bus = FakeBus()
        val tool = AskUserTool(bus)
        assertTrue(tool.invoke(buildJsonObject { put("question", " ") }, ctx(tool)).isError)
        assertTrue(
            tool.invoke(
                buildJsonObject {
                    put("question", "选")
                    put("options", kotlinx.serialization.json.buildJsonArray { })
                },
                ctx(tool),
            ).isError,
            "空选项拒",
        )
        assertTrue(
            tool.invoke(
                buildJsonObject {
                    put("question", "选")
                    put("options", kotlinx.serialization.json.buildJsonArray { repeat(9) { add(kotlinx.serialization.json.JsonPrimitive("o$it")) } })
                },
                ctx(tool),
            ).isError,
            "超 8 项拒",
        )
        assertTrue(
            tool.invoke(
                buildJsonObject {
                    put(
                        "questions",
                        kotlinx.serialization.json.buildJsonArray { repeat(5) { add(kotlinx.serialization.json.buildJsonObject { put("question", "q"); put("options", kotlinx.serialization.json.buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("a")) }) }) } },
                    )
                },
                ctx(tool),
            ).isError,
            "超 4 题拒",
        )
        assertTrue(bus.asked.isEmpty(), "拒在挂卡前")
    }

    @Test
    fun `多题中后题非法时整单拒绝且绝不先弹前题卡片`() = runBlocking {
        val bus = FakeBus()
        val tool = AskUserTool(bus)
        val out = tool.invoke(
            buildJsonObject {
                put(
                    "questions",
                    kotlinx.serialization.json.buildJsonArray {
                        add(
                            kotlinx.serialization.json.buildJsonObject {
                                put("question", "第 1 题合法？")
                                put("options", kotlinx.serialization.json.buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("是")) })
                            },
                        )
                        add(
                            kotlinx.serialization.json.buildJsonObject {
                                put("question", "第 2 题无选项")
                                put("options", kotlinx.serialization.json.buildJsonArray { })
                            },
                        )
                    },
                )
            },
            ctx(tool),
        )
        assertTrue(out.isError)
        assertTrue(bus.asked.isEmpty(), "第 2 题非法时不得提前向用户弹出第 1 题")
    }

    // —— present ——

    @Test
    fun `交付成功产出交付卡通道`(@TempDir dir: File) = runBlocking {
        val file = File(dir, "report.json").also { Files.write(it.toPath(), byteArrayOf(1)) }
        val tool = PresentTool(basesFor = { listOf(dir) })
        val out = tool.invoke(
            buildJsonObject {
                put("path", "report.json")
                put("description", "本周统计报表")
            },
            ctx(tool),
        )
        assertTrue(!out.isError, out.text)
        assertEquals(1, out.deliverables.size)
        assertEquals("file://" + file.absolutePath, out.deliverables.single().path)
        assertEquals("本周统计报表", out.deliverables.single().description)
        assertTrue("report.json" in out.text, "结果文本带文件名")
    }

    @Test
    fun `文件不存在可读拒绝`(@TempDir dir: File) = runBlocking {
        val tool = PresentTool(basesFor = { listOf(dir) })
        val out = tool.invoke(
            buildJsonObject { put("path", "nope.json"); put("description", "不存在") },
            ctx(tool),
        )
        assertTrue(out.isError)
        assertTrue("文件不存在" in out.text)
        assertTrue(out.deliverables.isEmpty(), "拒绝不产卡")
    }

    @Test
    fun `绝对路径与 file URI 直取`(@TempDir dir: File) = runBlocking {
        val file = File(dir, "a.png").also { Files.write(it.toPath(), byteArrayOf(1)) }
        val tool = PresentTool(basesFor = { listOf(dir) })
        val byAbs = tool.invoke(
            buildJsonObject { put("path", file.absolutePath); put("description", "d") },
            ctx(tool),
        )
        assertNotNull(byAbs.deliverables.singleOrNull())
        val byUri = tool.invoke(
            buildJsonObject { put("path", "file://" + file.absolutePath); put("description", "d") },
            ctx(tool),
        )
        assertNotNull(byUri.deliverables.singleOrNull())
    }

    @Test
    fun `present 无 permissionEnvironment 时也强制 canonical 沙箱边界，拒绝越界绝对路径、file URI 与遍历`(@TempDir root: File) = runBlocking {
        val sandbox = File(root, "sandbox").apply { mkdirs() }
        val outside = File(root, "outside").apply { mkdirs() }
        val secret = File(outside, "secret.txt").also { Files.write(it.toPath(), "secret".toByteArray()) }
        val inside = File(sandbox, "ok.txt").also { Files.write(it.toPath(), "ok".toByteArray()) }

        val tool = PresentTool(basesFor = { listOf(sandbox) })

        val byOutsideAbs = tool.invoke(
            buildJsonObject { put("path", secret.absolutePath); put("description", "leak") },
            ctx(tool),
        )
        assertTrue(byOutsideAbs.isError, "必须拒绝沙箱外绝对路径")
        assertTrue(byOutsideAbs.deliverables.isEmpty())

        val byOutsideUri = tool.invoke(
            buildJsonObject { put("path", "file://" + secret.absolutePath); put("description", "leak") },
            ctx(tool),
        )
        assertTrue(byOutsideUri.isError, "必须拒绝沙箱外 file:// URI")
        assertTrue(byOutsideUri.deliverables.isEmpty())

        val byTraversal = tool.invoke(
            buildJsonObject { put("path", "../outside/secret.txt"); put("description", "leak") },
            ctx(tool),
        )
        assertTrue(byTraversal.isError, "必须拒绝 .. 穿越到沙箱外")
        assertTrue(byTraversal.deliverables.isEmpty())

        val emptyBasesTool = PresentTool(basesFor = { emptyList() })
        val byEmptyBases = emptyBasesTool.invoke(
            buildJsonObject { put("path", inside.absolutePath); put("description", "no-root") },
            ctx(emptyBasesTool),
        )
        assertTrue(byEmptyBases.isError, "无授权根目录时必须默认拒绝")

        // Positive: canonical in-sandbox file still succeeds
        val ok = tool.invoke(
            buildJsonObject { put("path", inside.name); put("description", "safe") },
            ctx(tool),
        )
        assertTrue(!ok.isError, ok.text)
        assertEquals(1, ok.deliverables.size)
    }

    @Test
    fun `present 拒绝 UNC SMB 路径、file authority 逃逸、NUL 字节与指向沙箱外的符号链接或目录联接`(@TempDir root: File) = runBlocking {
        val sandbox = File(root, "sandbox").apply { mkdirs() }
        val outside = File(root, "outside").apply { mkdirs() }
        File(outside, "leak.png").writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

        val tool = PresentTool(basesFor = { listOf(sandbox) })
        val dangerousPaths = listOf(
            "\\\\attacker\\share\\x.png",
            "//attacker/share/x.png",
            "\\\\?\\C:\\Windows\\win.ini",
            "\\\\.\\pipe\\secret",
            "file://attacker/share/x.png",
            "file:////attacker/share/x.png",
            "ok.png\u0000.txt",
        )
        for (bad in dangerousPaths) {
            val res = tool.invoke(buildJsonObject { put("path", bad); put("description", "bad") }, ctx(tool))
            assertTrue(res.isError, "必须拒绝危险路径：$bad")
            assertTrue(res.deliverables.isEmpty(), "危险路径不得产卡：$bad")
        }

        // Symlink (or Windows NTFS junction) inside sandbox pointing to outside dir
        val linkDir = File(sandbox, "escape_link")
        var linked = runCatching {
            Files.createSymbolicLink(linkDir.toPath(), outside.toPath())
            true
        }.getOrDefault(false)
        if (!linked && System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
            val proc = ProcessBuilder("cmd.exe", "/c", "mklink", "/J", linkDir.absolutePath, outside.absolutePath)
                .redirectErrorStream(true).start()
            proc.inputStream.use { it.readBytes() }
            linked = proc.waitFor() == 0 && linkDir.exists()
        }
        assertTrue(linked, "测试环境必须能创建符号链接或 Windows 目录联接点以验证拦截")
        try {
            val viaLink = tool.invoke(
                buildJsonObject { put("path", "escape_link/leak.png"); put("description", "symlink-escape") },
                ctx(tool),
            )
            assertTrue(viaLink.isError, "沙箱内指向外部的符号链接/联接点必须被 canonical 校验拒绝")
            assertTrue(viaLink.deliverables.isEmpty())
        } finally {
            runCatching { Files.deleteIfExists(linkDir.toPath()) }
        }
    }
}
