package com.mine.mio.feature.tools.component

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.feature.tools.R

private val BreadcrumbChevronSize = 13.dp
private val BreadcrumbHorizontal = 12.dp
private val BreadcrumbVertical = 8.dp
private val BreadcrumbChipHorizontal = 6.dp
private val BreadcrumbChipVertical = 3.dp
private val BreadcrumbChipCorner = 8.dp
private val RootSwitcherHorizontal = 12.dp
private val RootSwitcherBottom = 8.dp
private val RootPillCorner = 999.dp
private val RootPillHorizontal = 10.dp
private val RootPillVertical = 5.dp
private val BannerCorner = 12.dp
private const val SubtleBgAlpha = 0.6f

internal data class DirectoryBreadcrumb(
    val label: String,
    val path: String,
)

// 将规范化路径（POSIX `/a/b/c` 或 Windows `D:/a/b`）拆成逐级可点面包屑。
internal fun parseDirectoryBreadcrumbs(path: String): List<DirectoryBreadcrumb> {
    val normalized = path.trim().replace('\\', '/')
    if (normalized.isEmpty()) return emptyList()
    if (normalized == "/") return listOf(DirectoryBreadcrumb(label = "/", path = "/"))
    val result = mutableListOf<DirectoryBreadcrumb>()
    val isDrivePath = normalized.length >= 2 && normalized[1] == ':'
    if (isDrivePath) {
        val drive = normalized.substring(0, 2)
        val rootPath = "$drive/"
        result += DirectoryBreadcrumb(label = drive, path = rootPath)
        val rest = normalized.substring(2).trim('/')
        if (rest.isNotEmpty()) {
            var acc = drive
            rest.split('/').filter { it.isNotEmpty() }.forEach { part ->
                acc = "$acc/$part"
                result += DirectoryBreadcrumb(label = part, path = acc)
            }
        }
        return result
    }
    if (normalized.startsWith("/")) {
        result += DirectoryBreadcrumb(label = "/", path = "/")
    }
    var acc = if (normalized.startsWith("/")) "" else "."
    normalized.trim('/').split('/').filter { it.isNotEmpty() }.forEach { part ->
        acc = if (acc == ".") part else "$acc/$part"
        result += DirectoryBreadcrumb(label = part, path = acc)
    }
    return result
}

// 最长前缀匹配当前路径对应的唯一根入口，避免 `/` 与其他路径同时高亮。
internal fun activeRootId(roots: List<HostDirectoryRoot>, currentPath: String): String? {
    val normCurrent = currentPath.trim().replace('\\', '/').let {
        if (it.length > 1) it.trimEnd('/') else it
    }
    if (normCurrent.isEmpty()) return null
    return roots
        .filter { root ->
            if (!root.accessible) return@filter false
            val normRoot = root.path.trim().replace('\\', '/').let {
                if (it.length > 1) it.trimEnd('/') else it
            }
            if (normRoot.isEmpty()) return@filter false
            normCurrent.equals(normRoot, ignoreCase = true) ||
                if (normRoot == "/") normCurrent.startsWith("/")
                else normCurrent.startsWith("$normRoot/", ignoreCase = true)
        }
        .maxByOrNull { it.path.trimEnd('/', '\\').length }
        ?.id
}

// 仅当存在多个互相独立的入口（如多盘符、Android 手机存储/私有目录、已建工作区）或当前路径不在任何已知根下时展示切换条，便于一键脱困；单树正常浏览靠面包屑直达。
internal fun filterSwitchableRoots(
    roots: List<HostDirectoryRoot>,
    currentPath: String = "",
): List<HostDirectoryRoot> =
    if (roots.size > 1 || (roots.isNotEmpty() && currentPath.isNotBlank() && activeRootId(roots, currentPath) == null)) {
        roots
    } else {
        emptyList()
    }

@Composable
internal fun DirectoryBreadcrumbBar(
    currentPath: String,
    onSelectPath: (String) -> Unit,
) {
    val crumbs = remember(currentPath) { parseDirectoryBreadcrumbs(currentPath) }
    val scrollState = rememberScrollState()
    LaunchedEffect(currentPath) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = BreadcrumbHorizontal, vertical = BreadcrumbVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
    ) {
        if (crumbs.isEmpty()) {
            Text(
                text = "/",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.secondary,
                modifier = Modifier.padding(horizontal = BreadcrumbChipHorizontal, vertical = BreadcrumbChipVertical),
            )
        } else {
            crumbs.forEachIndexed { index, crumb ->
                val isLast = index == crumbs.lastIndex
                if (index > 0) {
                    Icon(
                        imageVector = AppIcons.Chevron_Right,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(BreadcrumbChevronSize),
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(BreadcrumbChipCorner))
                        .background(
                            if (isLast) MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = SubtleBgAlpha)
                            else MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                        )
                        .clickable(enabled = !isLast) { onSelectPath(crumb.path) }
                        .padding(horizontal = BreadcrumbChipHorizontal, vertical = BreadcrumbChipVertical),
                ) {
                    Text(
                        text = crumb.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isLast) MaterialTheme.textColors.primary else MaterialTheme.textColors.secondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun DirectoryRootSwitcher(
    roots: List<HostDirectoryRoot>,
    currentPath: String,
    onSelectRoot: (HostDirectoryRoot) -> Unit,
) {
    val activeId = remember(roots, currentPath) { activeRootId(roots, currentPath) }
    val scrollState = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = RootSwitcherHorizontal)
            .padding(bottom = RootSwitcherBottom),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        roots.forEach { root ->
            val selected = root.id == activeId
            val containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = SubtleBgAlpha)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(RootPillCorner))
                    .background(containerColor)
                    .clickable { onSelectRoot(root) }
                    .padding(horizontal = RootPillHorizontal, vertical = RootPillVertical),
            ) {
                Text(
                    text = root.label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.textColors.secondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun StoragePermissionBanner(
    hint: String,
    onGrant: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = RootSwitcherHorizontal)
            .padding(bottom = RootSwitcherBottom)
            .clip(RoundedCornerShape(BannerCorner))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Text(
            text = hint,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.tools_workspace_directory_grant_storage),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier
                .clip(RoundedCornerShape(BreadcrumbChipCorner))
                .clickable(onClick = onGrant)
                .padding(horizontal = BreadcrumbChipHorizontal, vertical = BreadcrumbChipVertical),
        )
    }
}

@Composable
internal fun CreateFolderDialog(
    creating: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tools_workspace_directory_new_folder)) },
        text = {
            EditorTextField(
                value = name,
                onValueChange = { name = it },
                label = stringResource(R.string.tools_workspace_directory_new_folder_label),
                enabled = !creating,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = !creating && name.isNotBlank(),
            ) {
                Text(stringResource(R.string.tools_workspace_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !creating) {
                Text(stringResource(R.string.tools_assistant_workenv_bind_cancel))
            }
        },
    )
}

internal fun openAndroidStorageSettings(context: Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    } else {
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }
}
