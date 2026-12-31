package com.mine.mio.core.server.api

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ExecutionKind
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.SerializationException

/**
 * 双核 DTO / Model 缺省字段对齐回归测试（正例 + 反例）：
 * 验证全部 26 项与 Rust `mio-model` 对齐的请求 DTO 与领域模型在省略可选字段、传 null 或多出未知键时均无 `MissingFieldException`，
 * 同时真正必填字段缺失时仍严格抛 `SerializationException`。
 */
class DtoDefaultnessParityTest {

    private val json = ServerProtocol.json

    @Test
    fun `core request dtos decode cleanly when optional fields are omitted`() {
        val newChatEmpty = json.decodeFromString<NewChatDto>("{}")
        assertEquals("", newChatEmpty.assistantId)
        assertEquals("", newChatEmpty.modelId)
        assertNull(newChatEmpty.workspaceId)

        val newChatWithExtra = json.decodeFromString<NewChatDto>("""{"title":"QA Dual Core Parity"}""")
        assertEquals("", newChatWithExtra.assistantId)

        val sendChat = json.decodeFromString<SendChatDto>("""{"parts":[{"type":"text","content":"hi"}]}""")
        assertNull(sendChat.sessionId)
        assertEquals(NewChatDto(), sendChat.newChat)
        assertEquals("", sendChat.requestId)
        assertEquals(1, sendChat.parts.size)

        val regen = json.decodeFromString<RegenerateDto>("""{"messageId":"m-1"}""")
        assertEquals("m-1", regen.messageId)
        assertEquals("", regen.replyId)

        val choose = json.decodeFromString<ChooseModelDto>("""{"modelId":"gpt-5"}""")
        assertNull(choose.sessionId)
        assertEquals("", choose.assistantId)
        assertEquals("gpt-5", choose.modelId)
    }

    @Test
    fun `asset and platform request dtos decode cleanly with omitted optional fields and explicit nulls`() {
        val scope = json.decodeFromString<AutomationScopeDto>("""{"anchorType":"GLOBAL"}""")
        assertEquals("GLOBAL", scope.anchorType)
        assertEquals("", scope.anchorId)
        assertNull(scope.assistantId)

        val manualRun = json.decodeFromString<AutomationManualRunDto>("{}")
        assertEquals("", manualRun.sessionId)

        val mkdir = json.decodeFromString<HostDirectoryCreateDto>("""{"name":"docs"}""")
        assertEquals("", mkdir.workspaceId)
        assertEquals("", mkdir.parentPath)
        assertEquals("docs", mkdir.name)

        val strValEmpty = json.decodeFromString<StringValueDto>("{}")
        assertNull(strValEmpty.value)
        val strValNull = json.decodeFromString<StringValueDto>("""{"value":null}""")
        assertNull(strValNull.value)

        val regexGroup = json.decodeFromString<CreateRegexGroupDto>("""{"name":"Display"}""")
        assertEquals("Display", regexGroup.name)
        assertNull(regexGroup.ownerAssistantId)
        val regexGroupScoped = json.decodeFromString<CreateRegexGroupDto>(
            """{"name":"Private","ownerAssistantId":"a1"}""",
        )
        assertEquals("a1", regexGroupScoped.ownerAssistantId)

        val wsSave = json.decodeFromString<WebSearchSaveDto>(
            """{"service":{"id":"s1","toolName":"search_web","displayName":"Web","connection":{}}}""",
        )
        assertFalse(wsSave.creating)
        assertEquals(WebSearchEngine.ZHIPU, wsSave.service.connection.engine)

        val wsExec = json.decodeFromString<WebSearchExecuteDto>(
            """{"connection":{},"query":"mio parity"}""",
        )
        assertEquals(WebSearchEngine.ZHIPU, wsExec.connection.engine)
        assertEquals(5, wsExec.limit)

        val pluginOmitted = json.decodeFromString<PluginInstallRequestDto>("""{"stagingPath":"/tmp/p"}""")
        assertNull(pluginOmitted.confirmHighRisk)
        assertTrue(pluginOmitted.removeSource)

        val pluginNull = json.decodeFromString<PluginInstallRequestDto>(
            """{"stagingPath":"/tmp/p","confirmHighRisk":null}""",
        )
        assertNull(pluginNull.confirmHighRisk)

        val pluginTrue = json.decodeFromString<PluginInstallRequestDto>(
            """{"stagingPath":"/tmp/p","confirmHighRisk":true}""",
        )
        assertEquals(true, pluginTrue.confirmHighRisk)
    }

    @Test
    fun `media generation dtos decode cleanly when optional fields are omitted`() {
        val comfyDefs = json.decodeFromString<ComfyDefinitionsRequestDto>("""{"base":"http://127.0.0.1:8188"}""")
        assertEquals("", comfyDefs.key)

        val imgProfileJson = """{"id":"img-1","name":"Img","wireId":"gemini-image"}"""
        val imgAccess = json.decodeFromString<AdvancedImageAccessDto>("""{"profile":$imgProfileJson}""")
        assertEquals("", imgAccess.apiKey)

        val imgGen = json.decodeFromString<AdvancedImageGenRequestDto>(
            """{"profile":$imgProfileJson,"prompt":"a cat"}""",
        )
        assertEquals("", imgGen.apiKey)
        assertEquals("", imgGen.aspectRatio)

        val vidProfileJson = """{"id":"vid-1","name":"Vid","wireId":"seedance-1"}"""
        val vidAccess = json.decodeFromString<VideoAccessDto>("""{"profile":$vidProfileJson}""")
        assertEquals("", vidAccess.apiKey)

        val comfyVerify = json.decodeFromString<ComfyProfileTestRequestDto>(
            """{"base":"http://127.0.0.1:8188","graph":{}}""",
        )
        assertEquals("", comfyVerify.key)
        assertFalse(comfyVerify.video)

        val comfySubmit = json.decodeFromString<ComfyImageJobSubmitDto>(
            """{"source":{"mode":"ADVANCED","bindingId":"img-1","origin":"LIBRARY","prompt":"draw"}}""",
        )
        assertEquals("", comfySubmit.owner)
        assertEquals("", comfySubmit.operation)

        val videoSubmit = json.decodeFromString<VideoSubmitDto>("""{"profileId":"vid-1"}""")
        assertEquals("", videoSubmit.prompt)
        assertEquals("", videoSubmit.owner)
        assertEquals("", videoSubmit.operation)
    }

    @Test
    fun `core domain models decode cleanly with rust-aligned defaults`() {
        val task = json.decodeFromString<AutomationTask>("""{"id":"t1","title":"Nightly"}""")
        assertEquals("GLOBAL", task.anchorType)
        assertEquals("", task.anchorId)
        assertEquals(ExecutionKind.CHILD, task.execution)
        assertFalse(task.returnResult)

        val provider = json.decodeFromString<Provider>("""{"name":"OpenAI","type":"OpenAI"}""")
        assertEquals("", provider.id)
        assertEquals(ProviderType.OpenAI, provider.type)

        val model = json.decodeFromString<ModelInfo>("""{"wireId":"gpt-5","name":"GPT-5","providerId":"p1"}""")
        assertEquals("", model.id)

        val assistant = json.decodeFromString<Assistant>("""{"name":"Mio"}""")
        assertEquals("", assistant.id)

        val preset = json.decodeFromString<TavernPreset>("""{"name":"Default"}""")
        assertEquals("", preset.id)
        assertEquals(emptyList(), preset.entries)

        val regex = json.decodeFromString<RegexScript>("""{"name":"Strip","findRegex":"foo"}""")
        assertEquals("", regex.id)

        val conn = json.decodeFromString<WebSearchConnection>("{}")
        assertEquals(WebSearchEngine.ZHIPU, conn.engine)
    }

    @Test
    fun `missing genuinely required fields still fail closed with SerializationException`() {
        assertFailsWith<SerializationException> {
            json.decodeFromString<Provider>("""{"name":"NoType"}""")
        }
        assertFailsWith<SerializationException> {
            json.decodeFromString<WebSearchExecuteDto>("""{"connection":{}}""")
        }
        assertFailsWith<SerializationException> {
            json.decodeFromString<PluginInstallRequestDto>("{}")
        }
        assertFailsWith<SerializationException> {
            json.decodeFromString<AutomationScopeDto>("{}")
        }
        assertFailsWith<SerializationException> {
            json.decodeFromString<SendChatDto>("{}")
        }
    }
}
