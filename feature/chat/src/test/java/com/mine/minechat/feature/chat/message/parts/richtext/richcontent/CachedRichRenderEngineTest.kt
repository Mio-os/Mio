package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// CachedRichRenderEngine SVG 快照命中与委托单测。
class CachedRichRenderEngineTest {

    @TempDir
    lateinit var dir: File

    private class FakeDelegate : RichRenderEngine {
        var calls = 0

        override suspend fun render(spec: RichRenderSpec): RichSnapshotPayload {
            calls++
            return payload("fresh")
        }
    }

    private fun spec() = RichRenderSpec(
        id = RichBlockId(messageId = "m1", partIndex = 0, ordinal = 0),
        language = "mermaid",
        source = "graph TD; A-->B",
        widthPx = 1024,
    )

    @Test
    fun `常规通道命中仓零委托`() = runBlocking {
        val delegate = FakeDelegate()
        val engine: RichRenderEngine = CachedRichRenderEngine(RichContentSnapshotStore(dir, "v1"), delegate)
        engine.render(spec())
        val hit = engine.render(spec()) // 命中 ⇒ 不再委托
        assertEquals(1, delegate.calls)
        assertEquals("fresh", hit.svg)
    }

}

private fun payload(svg: String) =
    RichSnapshotPayload(aspectRatio = 2f, svg = svg)
