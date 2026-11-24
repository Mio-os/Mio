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
    var topMenuExpanded by mutableStateOf(false)
    var manipulating by mutableStateOf(false)

    fun togglePage(target: BrowserWindowPage) {
        editingUrl = false
        topMenuExpanded = false
        page = if (page == target) BrowserWindowPage.Web else target
    }

    companion object {
        val Saver = listSaver<BrowserWindowState, Any?>(
            save = {
                val g = it.geometry
                listOf(
                    g.viewport.width, g.viewport.height,
                    g.position.x, g.position.y, g.scale,
                    g.aspect.name, g.mode.name, g.resumeMode.name,
                    g.capsulePosition?.x, g.capsulePosition?.y,
                )
            },
            restore = {
                BrowserWindowState(
                    BrowserWindowGeometry(
                        viewport = BrowserWindowSize(it[0] as Float, it[1] as Float),
                        position = BrowserWindowPosition(it[2] as Float, it[3] as Float),
                        scale = it[4] as Float,
                        aspect = runCatching { BrowserWindowAspect.valueOf(it[5] as String) }.getOrDefault(BrowserWindowAspect.Compact2x3),
                        mode = BrowserWindowMode.valueOf(it[6] as String),
                        resumeMode = BrowserWindowMode.valueOf(it[7] as String),
                        capsulePosition = (it[8] as Float?)?.let { x -> BrowserWindowPosition(x, it[9] as Float) },
                    ),
                )
            },
        )
    }
}

internal enum class BrowserWindowPage { Web, Tabs, Tools, Targets }
