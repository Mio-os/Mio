package com.mine.mio.feature.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue

/** Display state is separate from BrowserSession, which owns the live multi-tab WebViews. */
internal class BrowserWindowState(initial: BrowserWindowGeometry) {
    var geometry by mutableStateOf(initial)
    var page by mutableStateOf(BrowserWindowPage.Web)
    var editingUrl by mutableStateOf(false)
    var manipulating by mutableStateOf(false)

    fun togglePage(target: BrowserWindowPage) {
        editingUrl = false
        page = if (page == target) BrowserWindowPage.Web else target
    }

    companion object {
        val Saver = listSaver<BrowserWindowState, Any?>(
            save = {
                val g = it.geometry
                listOf(
                    g.floating.x, g.floating.y, g.floating.width, g.floating.height,
                    g.aspect.name, g.mode.name, g.resumeMode.name,
                    g.capsulePosition?.x, g.capsulePosition?.y,
                )
            },
            restore = {
                BrowserWindowState(
                    BrowserWindowGeometry(
                        floating = BrowserWindowBounds(it[0] as Float, it[1] as Float, it[2] as Float, it[3] as Float),
                        aspect = runCatching { BrowserWindowAspect.valueOf(it[4] as String) }.getOrDefault(BrowserWindowAspect.Portrait9x16),
                        mode = BrowserWindowMode.valueOf(it[5] as String),
                        resumeMode = BrowserWindowMode.valueOf(it[6] as String),
                        capsulePosition = (it[7] as Float?)?.let { x -> BrowserWindowPosition(x, it[8] as Float) },
                    ),
                )
            },
        )
    }
}

internal enum class BrowserWindowPage { Web, Tabs, Tools, Targets }
