package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine

private const val DefaultReloadContentDescription = "刷新"

/**
 * 统一 Web / 沙箱宿主脚手架（供 `McpAppDialog` 与 `PluginUiScreen` 共用）：
 * 封装 `Scaffold` + `TopAppBar` + `MioDivider` + IME 内边距消费，统一走 `LocalSurfaceEngine`、
 * `LocalMioIconPack` 与 `MioIconButton`，使业务层零裸 M3 脚手架/顶栏调用。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MioWebHostScaffold(
    title: String,
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    navigationIconKey: MioIconKey = MioIconKey.Back,
    navigationContentDescription: String? = null,
    onReload: (() -> Unit)? = null,
    reloadContentDescription: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (Modifier) -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    val iconPack = LocalMioIconPack.current
    val iconSize = MaterialTheme.mioIcons.md
    val canvasColor = engine.pageCanvasColor(MaterialTheme.colorScheme.surface)
    val resolvedNavDescription = navigationContentDescription ?: stringResource(
        if (navigationIconKey == MioIconKey.Close) R.string.common_close else R.string.settings_back,
    )
    val resolvedReloadDescription = reloadContentDescription ?: DefaultReloadContentDescription

    Scaffold(
        modifier = modifier,
        containerColor = canvasColor,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        MioIconButton(onClick = onNavigateUp) {
                            Icon(
                                imageVector = iconPack.resolve(navigationIconKey),
                                contentDescription = resolvedNavDescription,
                                modifier = Modifier.size(iconSize),
                            )
                        }
                    },
                    actions = {
                        if (onReload != null) {
                            MioIconButton(onClick = onReload) {
                                Icon(
                                    imageVector = iconPack.resolve(MioIconKey.Refresh),
                                    contentDescription = resolvedReloadDescription,
                                    modifier = Modifier.size(iconSize),
                                )
                            }
                        }
                        actions()
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = canvasColor,
                        scrolledContainerColor = canvasColor,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
                MioDivider(
                    thickness = MaterialTheme.mioBorders.hairline,
                    color = engine.dividerColor(MaterialTheme.colorScheme.outlineVariant),
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
        ) {
            content(Modifier.weight(1f).fillMaxWidth())
        }
    }
}
