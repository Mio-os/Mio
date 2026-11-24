package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Audit the production assembler with image-only input and a regeneration history. */
class ImageTurnAttributionAuditTest {
    private val fixtures = ChatPromptAssemblerRouteTest()
    private val assembler = fixtures.assembler(mapOf(
        BUILTIN_PRESET_ID to DefaultPresetFactory.createMinimal().copy(id = BUILTIN_PRESET_ID),
    ))
    private val photo = "file:///audit/photo.png"

    @Test
    fun `new image-only input belongs after the previous assistant reply`() = runBlocking {
        val messages = assembler.assemble(
            fixtures.assistant(""), SessionConfig(), "vision-model",
            listOf(
                ChatMessage("old-user", ChatRole.User, listOf(ChatMessagePart.Text("old question"))),
                ChatMessage("old-answer", ChatRole.Assistant, listOf(ChatMessagePart.Text("old answer"))),
            ),
            listOf(ChatMessagePart.Image(photo)),
        ).messages
        assertEquals("user", messages.last().role, "A new image must create its own final user turn: $messages")
        assertEquals(listOf(PromptImage(photo)), messages.last().images)
        assertTrue(messages.dropLast(1).none { it.images.isNotEmpty() }, "Do not attach the new image to old-user")
    }

    @Test
    fun `regeneration retains the original user image`() = runBlocking {
        val messages = assembler.assemble(
            fixtures.assistant(""), SessionConfig(), "vision-model",
            listOf(ChatMessage("original", ChatRole.User,
                listOf(ChatMessagePart.Text("describe this"), ChatMessagePart.Image(photo)))),
            emptyList(),
        ).messages
        assertEquals(listOf(PromptImage(photo)), messages.last { it.role == "user" }.images,
            "Regeneration must retain the image attached to the original request")
    }
}
