package com.mine.minechat.feature.chat.composer

import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.MorphPopup
import com.mine.minechat.core.designsystem.component.rememberAppPopoverState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.navigation.SessionConfigTarget
import org.koin.compose.koinInject

internal enum class SessionView(val title: String) { Chat("对话"), Trace("轨迹"), Stats("统计") }
private val menuRadius = 20.dp
private const val pathPreviewChars = 28

@Composable
internal fun SessionViewMenu(
    selected: SessionView, select: (SessionView) -> Unit, bindings: ComposerBindings, config: SessionConfig?,
    editDirectory: () -> Unit, button: @Composable (() -> Unit) -> Unit,
) {
    val menu = rememberAppPopoverState()
    val haze = bindings.hazeState
    MorphPopup(expanded = menu.expanded, onDismiss = menu::dismiss, cornerRadius = menuRadius,
        surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, haze), hazeState = haze,
        hideAnchorWhileOpen = true, anchor = { button(menu::toggle) }) {
        SessionView.entries.forEach { view ->
            val icon = when (view) {
                SessionView.Chat -> AppIcons.Chat_Text
                SessionView.Trace -> AppIcons.History
                SessionView.Stats -> AppIcons.Chat_Gauge
            }
            ConfigBoxRow({ ConfigBoxIcon(icon) }, view.title, "", selected = selected == view) {
                menu.dismiss(); select(view)
            }
        }
        HorizontalDivider()
        val workspace = if (bindings.sessionId.isBlank()) {
            val selection: ChatSelection = koinInject()
            val draft by selection.draftWorkspace.collectAsStateWithLifecycle()
            draft ?: config
        } else config
        val bound = workspace?.workenvId?.isNotBlank() == true
        ConfigBoxRow({ ConfigBoxIcon(AppIcons.Workenv_Folder) }, "工作目录",
            if (bound) workspace!!.workspaceCwd.let { if (it.length > pathPreviewChars) compactWorkspacePath(it) else it } else "未绑定工作区") {
            menu.dismiss()
            if (bound) editDirectory() else bindings.onOpenSessionConfig(SessionConfigTarget.Inject, config)
        }
    }
}

internal fun compactWorkspacePath(path: String): String {
    val lastSlash = path.lastIndexOf('/')
    return if (lastSlash > 0) "...${path.substring(lastSlash)}" else path
}
