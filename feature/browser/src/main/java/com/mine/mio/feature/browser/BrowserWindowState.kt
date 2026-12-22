package com.mine.mio.feature.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue

internal enum class BrowserBarPosition { Top, Bottom }

/** 浏览器外壳展示态（独立于底层持有 WebView 多标签池的 BrowserSession）。 */
internal class BrowserWindowState(
    initial: BrowserWindowGeometry,
    initialBarPosition: BrowserBarPosition = BrowserBarPosition.Top,
) {
    var geometry by mutableStateOf(initial)
    var page by mutableStateOf(BrowserWindowPage.Web)
    var barPosition by mutableStateOf(initialBarPosition)
    var editingUrl by mutableStateOf(false)
    var topMenuExpanded by mutableStateOf(false)
    var overflowMenuOpen by mutableStateOf(false)
    var targetsSheetOpen by mutableStateOf(false)
    var manipulating by mutableStateOf(false)

    fun togglePage(target: BrowserWindowPage) {
        editingUrl = false
        topMenuExpanded = false
        overflowMenuOpen = false
        targetsSheetOpen = false
        page = if (page == target) BrowserWindowPage.Web else target
    }

    fun dismissOverlays() {
        editingUrl = false
        topMenuExpanded = false
        overflowMenuOpen = false
        targetsSheetOpen = false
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
                    it.barPosition.name,
                )
            },
            restore = {
                val savedBar = (it.getOrNull(10) as? String)?.let { raw ->
                    BrowserBarPosition.entries.firstOrNull { pos -> pos.name == raw }
                } ?: BrowserBarPosition.Top
                val savedAspect = BrowserWindowAspect.entries.firstOrNull { a -> a.name == it[5] as? String }
                    ?: BrowserWindowAspect.Compact2x3
                BrowserWindowState(
                    initial = BrowserWindowGeometry(
                        viewport = BrowserWindowSize(it[0] as Float, it[1] as Float),
                        position = BrowserWindowPosition(it[2] as Float, it[3] as Float),
                        scale = it[4] as Float,
                        aspect = savedAspect,
                        mode = BrowserWindowMode.valueOf(it[6] as String),
                        resumeMode = BrowserWindowMode.valueOf(it[7] as String),
                        capsulePosition = (it[8] as Float?)?.let { x -> BrowserWindowPosition(x, it[9] as Float) },
                    ),
                    initialBarPosition = savedBar,
                )
            },
        )
    }
}

internal enum class BrowserWindowPage { Web, Tabs }
