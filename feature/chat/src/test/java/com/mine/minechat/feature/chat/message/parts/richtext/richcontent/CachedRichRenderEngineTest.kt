package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// CachedRichRenderEngine 定格通道单测：定格请求跳读必真渲、成功照常落仓同键覆盖；常规通道命中零委托。
class CachedRichRenderEngineTest {

    @TempDir
    lateinit var dir: File

    private class FakeDelegate : RichRenderEngine {
        var calls = 0

        override suspend fun render(spec: RichRenderSpec, document: String?): RichSnapshotPayload {
            calls++
            return if (document != null) payload("freeze:$document") else payload("fresh")
        }
    }

    private fun spec() = RichRenderSpec(
        id = RichBlockId(messageId = "m1", partIndex = 0, ordinal = 0),
        language = "html",
        source = "<html>x</html>",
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

    @Test
    fun `定格通道跳读仍真渲并覆盖同键`() = runBlocking {
        val delegate = FakeDelegate()
        val engine: RichRenderEngine = CachedRichRenderEngine(RichContentSnapshotStore(dir, "v1"), delegate)
        engine.render(spec()) // fresh 落仓
        val frozen = engine.render(spec(), document = "<html>定格</html>") // 跳读 ⇒ 真渲
        assertEquals(2, delegate.calls, "定格必须真渲（命中旧帧等于没按）")
        assertEquals("freeze:<html>定格</html>", frozen.svg)
        val after = engine.render(spec()) // 再常规 ⇒ 命中的是覆盖后的定格产物
        assertEquals(2, delegate.calls, "覆盖后仓命中，不再委托")
        assertEquals(frozen, after, "仓内真相 = 定格产物")
    }
}

private fun payload(svg: String) =
    RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Svg, aspectRatio = 2f, svg = svg)
