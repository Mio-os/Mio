package com.mine.mio.core.designsystem.component

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.HostDirectoryRoot

private val BreadcrumbChevronSize = 13.dp
private val BreadcrumbHorizontal = 12.dp
private val BreadcrumbVertical = 8.dp
private val BreadcrumbChipHorizontal = 6.dp
private val BreadcrumbChipVertical = 3.dp
private val BreadcrumbChipCorner = 8.dp
private val RootSwitcherHorizontal = 12.dp
private val RootSwitcherBottom = 8.dp
private val RootPillHorizontal = 10.dp
private val RootPillVertical = 5.dp
private val BannerCorner = 12.dp

data class HostDirectoryBreadcrumb(
    val label: String,
    val path: String,
)

// 将规范化路径（POSIX `/a/b/c` 或 Windows `D:/a/b`）拆成逐级可点面包屑。
fun parseHostDirectoryBreadcrumbs(path: String): List<HostDirectoryBreadcrumb> {
    val normalized = path.trim().replace('\\', '/')
    if (normalized.isEmpty()) return emptyList()
    if (normalized == "/") return listOf(HostDirectoryBreadcrumb(label = "/", path = "/"))
    val result = mutableListOf<HostDirectoryBreadcrumb>()
    val isDrivePath = normalized.length >= 2 && normalized[1] == ':'
    if (isDrivePath) {
        val drive = normalized.substring(0, 2)
        result += HostDirectoryBreadcrumb(label = drive, path = "$drive/")
        val rest = normalized.substring(2).trim('/')
        if (rest.isNotEmpty()) {
            var acc = drive
            rest.split('/').filter { it.isNotEmpty() }.forEach { part ->
                acc = "$acc/$part"
                result += HostDirectoryBreadcrumb(label = part, path = acc)
            }
        }
        return result
    }
    if (normalized.startsWith("/")) {
        result += HostDirectoryBreadcrumb(label = "/", path = "/")
    }
    var acc = if (normalized.startsWith("/")) "" else "."
    normalized.trim('/').split('/').filter { it.isNotEmpty() }.forEach { part ->
        acc = if (acc == ".") part else "$acc/$part"
        result += HostDirectoryBreadcrumb(label = part, path = acc)
    }
    return result
}

fun activeHostRootId(roots: List<HostDirectoryRoot>, currentPath: String): String? {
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

fun filterSwitchableHostRoots(
    roots: List<HostDirectoryRoot>,
    currentPath: String = "",
): List<HostDirectoryRoot> =
    if (roots.size > 1 || (roots.isNotEmpty() && currentPath.isNotBlank() && activeHostRootId(roots, currentPath) == null)) {
        roots
    } else {
        emptyList()
    }

@Composable
internal fun HostDirectoryBreadcrumbBar(
    currentPath: String,
    onSelectPath: (String) -> Unit,
) {
    val crumbs = remember(currentPath) { parseHostDirectoryBreadcrumbs(currentPath) }
    val scrollState = rememberScrollState()
    val chipShape = MaterialTheme.mioShapes.shapeFor(BreadcrumbChipCorner)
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
            val iconPack = LocalMioIconPack.current
            val engine = LocalSurfaceEngine.current
            crumbs.forEachIndexed { index, crumb ->
                val isLast = index == crumbs.lastIndex
                if (index > 0) {
                    Icon(
                        imageVector = iconPack.resolve(MioIconKey.ChevronRight),
                        contentDescription = null,
                        tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(BreadcrumbChevronSize),
                    )
                }
                val activeChipMod = if (isLast) {
                    Modifier.surface(engine.surface(SurfaceSlot.ControlInset, null), chipShape)
                } else {
                    Modifier
                }
                Box(
                    modifier = Modifier
                        .then(activeChipMod)
                        .clip(chipShape)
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
internal fun HostDirectoryRootSwitcher(
    roots: List<HostDirectoryRoot>,
    currentPath: String,
    onSelectRoot: (HostDirectoryRoot) -> Unit,
) {
    val activeId = remember(roots, currentPath) { activeHostRootId(roots, currentPath) }
    val scrollState = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = RootSwitcherHorizontal)
            .padding(bottom = RootSwitcherBottom),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        val engine = LocalSurfaceEngine.current
        val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
        roots.forEach { root ->
            val selected = root.id == activeId
            val pillSurface = if (selected) {
                engine.surface(SurfaceSlot.CardSelected, null)
            } else {
                engine.surface(SurfaceSlot.ControlInset, null)
            }
            Box(
                modifier = Modifier
                    .surface(pillSurface, pillShape)
                    .clip(pillShape)
                    .clickable { onSelectRoot(root) }
                    .padding(horizontal = RootPillHorizontal, vertical = RootPillVertical),
            ) {
                Text(
                    text = root.label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) {
                        LocalMioStyleKit.current.controlRenderer.selectedCardContentColor()
                    } else {
                        MaterialTheme.textColors.secondary
                    },
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun HostStoragePermissionBanner(
    hint: String,
    onGrant: (() -> Unit)?,
) {
    val engine = LocalSurfaceEngine.current
    val bannerShape = MaterialTheme.mioShapes.shapeFor(BannerCorner)
    val chipShape = MaterialTheme.mioShapes.shapeFor(BreadcrumbChipCorner)
    val bannerTextColor = engine.badgeContentColor()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = RootSwitcherHorizontal)
            .padding(bottom = RootSwitcherBottom)
            .surface(engine.surface(SurfaceSlot.Badge, null), bannerShape)
            .clip(bannerShape)
            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Text(
            text = hint,
            style = MaterialTheme.typography.labelSmall,
            color = bannerTextColor,
            modifier = Modifier.weight(1f),
        )
        if (onGrant != null) {
            Text(
                text = stringResource(R.string.dir_browser_grant_storage),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = bannerTextColor,
                modifier = Modifier
                    .clip(chipShape)
                    .clickable(onClick = onGrant)
                    .padding(horizontal = BreadcrumbChipHorizontal, vertical = BreadcrumbChipVertical),
            )
        }
    }
}

@Composable
internal fun HostCreateFolderDialog(
    creating: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    MioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dir_browser_new_folder)) },
        text = {
            EditorTextField(
                value = name,
                onValueChange = { name = it },
                label = stringResource(R.string.dir_browser_new_folder_label),
                enabled = !creating,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            MioTextButton(
                onClick = { onConfirm(name) },
                enabled = !creating && name.isNotBlank(),
            ) {
                Text(stringResource(R.string.dir_browser_confirm))
            }
        },
        dismissButton = {
            MioTextButton(onClick = onDismiss, enabled = !creating) {
                Text(stringResource(R.string.dir_browser_cancel))
            }
        },
    )
}

fun openAndroidAllFilesSettings(context: Context) {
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
