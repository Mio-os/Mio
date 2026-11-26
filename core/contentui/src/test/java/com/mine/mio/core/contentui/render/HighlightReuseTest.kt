package com.mine.mio.core.contentui.render

import com.mine.mio.core.designsystem.theme.lightCodeHighlightColors
import com.mine.mio.core.designsystem.theme.darkCodeHighlightColors
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class HighlightReuseTest {
    @Test fun hundredsOfDraftsDoNotEvictFinishedHighlightAndLargeSourcesKeepTheirColors() = runBlocking {
        val colors = lightCodeHighlightColors()
        val stable = "def stable_cache_fixture():\n    return 'unchanged'"
        val rendered = prepareHighlighted(stable, "python", colors, true)
        repeat(200) { prepareHighlighted("print($it)" + " ".repeat(it), "python", colors, false) }
        assertSame(rendered, HighlightCache.get(stable, "python", colors))
        val long = "value = 'colored' # comment\n".repeat(2500)
        assertTrue(long.length > 50000)
        val highlighted = prepareHighlighted(long, "python", colors, true)
        assertEquals(long, highlighted.text)
        assertTrue(highlighted.spanStyles.isNotEmpty())
        val dark = prepareHighlighted(stable, "python", darkCodeHighlightColors(), true)
        assertNotEquals(rendered.spanStyles, dark.spanStyles)
    }
}
