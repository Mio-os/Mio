package com.mine.mio.core.runtime

import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.RunMode
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FlowAttachmentDeliveryReproTest {
    @Test
    fun `flow first model request receives the image attached to its user input`() = runTest {
        val image = "data:image/png;base64,aW1hZ2U="
        for (mode in listOf(RunMode.FREE, RunMode.FLOW)) {
            val f = Fixture(backgroundScope, answers("image analysis"))
            f.models.rows["m"] = f.models.rows.getValue("m").copy(inputModalities = setOf(Modality.TEXT, Modality.IMAGE))
            f.sessions.rows["s"] = f.sessions.rows.getValue("s").copy(
                config = SessionConfig(chatModelId = "m", runMode = mode, flowId = "g"),
            )
            val id = f.commands.submitExternal("s", listOf(
                ChatMessagePart.Text("Analyze the attached image"), ChatMessagePart.Image(image),
            ))
            assertEquals(AgentRunView.State.COMPLETED, f.queries.awaitRun(id)?.state)
            assertEquals(listOf(image), f.stream.requests.single().messages.flatMap { it.images }.map { it.url },
                "$mode must preserve the attached input when constructing the first model request")
        }
    }
}
