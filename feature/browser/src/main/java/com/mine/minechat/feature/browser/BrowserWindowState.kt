package com.mine.minechat.feature.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue

/** Display state is separate from BrowserSession, which owns the live WebView. */
internal class BrowserWindowState(initial: BrowserWindowGeometry) {
    var geometry by mutableStateOf(initial)
    var page by mutableStateOf(BrowserWindowPage.Web)
    var manipulating by mutableStateOf(false)

    fun toggleTools() {
        page = if (page == BrowserWindowPage.Tools) BrowserWindowPage.Web else BrowserWindowPage.Tools
    }

    companion object {
        val Saver = listSaver<BrowserWindowState, Any?>(
            save = {
                val g = it.geometry
                listOf(g.viewport.width, g.viewport.height, g.floating.x, g.floating.y, g.floating.scale,
                    g.mode.name, g.resumeMode.name, g.capsulePosition?.x, g.capsulePosition?.y)
            },
            restore = {
                BrowserWindowState(BrowserWindowGeometry(
                    BrowserWindowSize(it[0] as Float, it[1] as Float),
                    BrowserWindowPose(it[2] as Float, it[3] as Float, it[4] as Float),
                    BrowserWindowMode.valueOf(it[5] as String), BrowserWindowMode.valueOf(it[6] as String),
                    (it[7] as Float?)?.let { x -> BrowserWindowPosition(x, it[8] as Float) },
                ))
            },
        )
    }
}

internal enum class BrowserWindowPage { Web, Tools, Targets }
