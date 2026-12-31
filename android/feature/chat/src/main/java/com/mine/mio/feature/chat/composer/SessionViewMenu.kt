package com.mine.mio.feature.chat.composer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MorphPopup
import com.mine.mio.core.designsystem.component.rememberAppPopoverState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.chat.attachments.rememberChatFileOpener
import com.mine.mio.feature.chat.navigation.LocalSessionDirectoryEditor
import org.koin.compose.koinInject

internal enum class SessionView(val title: String) { Chat("对话"), Trace("轨迹"), Stats("统计") }
private enum class SessionViewMenuPage { Main, Directory }

private val menuRadius = 20.dp
private val mainMenuWidth = 224.dp
private val directoryMenuMaxWidth = 344.dp
private const val pathPreviewChars = 28

@Composable
internal fun SessionViewMenu(
    selected: SessionView,
    select: (SessionView) -> Unit,
    bindings: ComposerBindings,
    config: SessionConfig?,
    configOwner: SessionConfigOwner?,
    button: @Composable (() -> Unit) -> Unit,
) {
    val menu = rememberAppPopoverState()
    var page by rememberSaveable(configOwner) { mutableStateOf(SessionViewMenuPage.Main) }
    val openFile = rememberChatFileOpener()
    val haze = bindings.hazeState
    MorphPopup(
        expanded = menu.expanded,
        onDismiss = menu::dismiss,
        cornerRadius = menuRadius,
        maxWidth = directoryMenuMaxWidth,
        intrinsicWidth = false,
        animateSizeChanges = true,
        surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, haze),
        hazeState = haze,
        hideAnchorWhileOpen = true,
        anchor = {
            button {
                if (!menu.expanded) {
                    page = SessionViewMenuPage.Main
                    menu.open()
                } else {
                    menu.dismiss()
                }
            }
        },
    ) {
        when (page) {
            SessionViewMenuPage.Main -> SessionViewMainRows(
                selected = selected,
                select = {
                    menu.dismiss()
                    select(it)
                },
                bindings = bindings,
                config = config,
                canEditDirectory = configOwner != null,
                onOpenDirectory = { page = SessionViewMenuPage.Directory },
            )
            SessionViewMenuPage.Directory -> {
                BackHandler(
                    enabled = menu.expanded &&
                        page == SessionViewMenuPage.Directory &&
                        com.mine.mio.core.designsystem.component.LocalNavForeground.current,
                ) {
                    page = SessionViewMenuPage.Main
                }
                configOwner?.let { owner ->
                    LocalSessionDirectoryEditor.current(
                        owner,
                        { page = SessionViewMenuPage.Main },
                        { path, displayName ->
                            menu.dismiss()
                            openFile(path, displayName)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionViewMainRows(
    selected: SessionView,
    select: (SessionView) -> Unit,
    bindings: ComposerBindings,
    config: SessionConfig?,
    canEditDirectory: Boolean,
    onOpenDirectory: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    Column(modifier = Modifier.width(mainMenuWidth)) {
        SessionView.entries.forEach { view ->
            val icon = iconPack.resolve(
                when (view) {
                    SessionView.Chat -> MioIconKey.ChatText
                    SessionView.Trace -> MioIconKey.History
                    SessionView.Stats -> MioIconKey.ChatGauge
                },
            )
            ConfigBoxRow({ ConfigBoxIcon(icon) }, view.title, "", selected = selected == view) {
                select(view)
            }
        }
        MioDivider()
        val selection: ChatSelection = koinInject()
        val workspaceRepo: WorkspaceRepository = koinInject<com.mine.mio.core.domain.api.MioApi>().assets.workspaces
        val workspaces by workspaceRepo.workspaces.collectAsStateWithLifecycle(emptyList())
        val activeWsId by selection.currentWorkspaceId.collectAsStateWithLifecycle()
        val targetWsId = config?.workspaceId?.takeIf { it.isNotBlank() } ?: activeWsId
        val wsPath = workspaces.firstOrNull { it.id == targetWsId }?.path?.trim().orEmpty()
        val cwd = wsPath.ifBlank { config?.workspaceCwd?.trim().orEmpty() }
        val subtitle = when {
            cwd.isBlank() -> "默认目录"
            cwd.length > pathPreviewChars -> compactWorkspacePath(cwd)
            else -> cwd
        }
        ConfigBoxRow({ ConfigBoxIcon(iconPack.resolve(MioIconKey.Folder)) }, "工作目录", subtitle) {
            if (canEditDirectory) onOpenDirectory()
        }
    }
}

internal fun compactWorkspacePath(path: String): String {
    val trimmed = path.trimEnd('/', '\\')
    val lastSep = trimmed.lastIndexOfAny(charArrayOf('/', '\\'))
    return if (lastSep > 0) "...${trimmed.substring(lastSep)}" else path
}
