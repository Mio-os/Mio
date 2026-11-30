package com.mine.mio.feature.chat.composer

import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.MorphPopup
import com.mine.mio.core.designsystem.component.rememberAppPopoverState
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.chat.navigation.SessionConfigTarget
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
        val cwd = workspace?.workspaceCwd?.trim().orEmpty()
        val subtitle = when {
            cwd.isBlank() -> "默认目录"
            cwd.length > pathPreviewChars -> compactWorkspacePath(cwd)
            else -> cwd
        }
        ConfigBoxRow({ ConfigBoxIcon(AppIcons.Workenv_Folder) }, "工作目录", subtitle) {
            menu.dismiss()
            editDirectory()
        }
    }
}

internal fun compactWorkspacePath(path: String): String {
    val trimmed = path.trimEnd('/', '\\')
    val lastSep = trimmed.lastIndexOfAny(charArrayOf('/', '\\'))
    return if (lastSep > 0) "...${trimmed.substring(lastSep)}" else path
}
