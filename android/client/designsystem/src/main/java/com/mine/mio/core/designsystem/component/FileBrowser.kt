package com.mine.mio.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import com.mine.mio.core.designsystem.theme.textColors

private val entryIconSize = 20.dp
private val noListBottomPadding = 0.dp
// 目录切换 Shared Axis X 动效参数：220ms 轻横滑（1/5 宽）+ 淡入淡出，进深向右→左，回退反向
private const val DirectoryAnimMillis = 220
private const val DirectorySlideDivisor = 5

private data class FileBrowserPage<T>(
    val breadcrumb: List<String>,
    val entries: List<T>,
)

// entrySizeBytes 返回 null 表示目录。面包屑回调的 -1 表示根目录。
@Composable
fun <T> FileBrowser(
    rootLabel: String,
    breadcrumb: List<String>,
    entries: List<T>,
    entryName: (T) -> String,
    entrySizeBytes: (T) -> Long?,
    emptyText: String,
    onBreadcrumbClick: (Int) -> Unit,
    onEntryClick: (T) -> Unit,
    onEntryMore: (T) -> Unit,
    modifier: Modifier = Modifier,
    listBottomPadding: Dp = noListBottomPadding,
) {
    val topInset = LocalSettingsTabsTopInset.current
    val motion = MaterialTheme.mioMotion
    val reducedMotion = LocalReducedMotion.current
    AnimatedContent(
        targetState = FileBrowserPage(breadcrumb, entries),
        contentKey = { it.breadcrumb },
        transitionSpec = { directorySharedAxisX(motion, reducedMotion) },
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds(),
        label = "FileBrowserDirectory",
    ) { page ->
        if (page.entries.isEmpty()) {
            Column(modifier = Modifier.fillMaxSize().padding(top = topInset)) {
                FileBreadcrumb(rootLabel, page.breadcrumb, onBreadcrumbClick)
                EmptyStateHint(text = emptyText, modifier = Modifier.fillMaxSize())
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = topInset, bottom = listBottomPadding),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioShapes.groupItemSpacing),
            ) {
                FileBreadcrumb(rootLabel, page.breadcrumb, onBreadcrumbClick)
                page.entries.forEachIndexed { index, entry ->
                    FileBrowserCard(
                        name = entryName(entry),
                        sizeBytes = entrySizeBytes(entry),
                        isFirst = index == 0,
                        isLast = index == page.entries.lastIndex,
                        onClick = { onEntryClick(entry) },
                        onMore = { onEntryMore(entry) },
                    )
                }
            }
        }
    }
}

// Shared Axis X 目录切换转场：按面包屑深度判方向（进子目录正向、回上一级反向），同目录刷新不触发转场。
private fun <T> AnimatedContentTransitionScope<FileBrowserPage<T>>.directorySharedAxisX(
    motion: StyleMotionTokens,
    reducedMotion: Boolean,
): ContentTransform {
    val dir = if (targetState.breadcrumb.size >= initialState.breadcrumb.size) 1 else -1
    val slideSpec = motion.tweenSpec<IntOffset>(DirectoryAnimMillis, easing = FastOutSlowInEasing, reducedMotion = reducedMotion)
    val fadeSpec = motion.tweenSpec<Float>(DirectoryAnimMillis, easing = FastOutSlowInEasing, reducedMotion = reducedMotion)
    return ((slideInHorizontally(slideSpec) { it / DirectorySlideDivisor * dir } + fadeIn(fadeSpec)) togetherWith
        (slideOutHorizontally(slideSpec) { -it / DirectorySlideDivisor * dir } + fadeOut(fadeSpec)))
        .using(SizeTransform(clip = false))
}

@Composable
private fun FileBreadcrumb(
    rootLabel: String,
    breadcrumb: List<String>,
    onBreadcrumbClick: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(bottom = Dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BreadcrumbSegment(rootLabel, isCurrent = breadcrumb.isEmpty()) { onBreadcrumbClick(-1) }
        breadcrumb.forEachIndexed { index, name ->
            if (index > 0 || rootLabel != "/") {
                Text(
                    text = "/",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.textColors.secondary,
                )
            }
            BreadcrumbSegment(name, isCurrent = index == breadcrumb.lastIndex) { onBreadcrumbClick(index) }
        }
    }
}

@Composable
private fun BreadcrumbSegment(label: String, isCurrent: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = if (isCurrent) MaterialTheme.textColors.primary else MaterialTheme.textColors.link,
        modifier = Modifier.clickable(enabled = !isCurrent, onClick = onClick),
    )
}

@Composable
private fun FileBrowserCard(
    name: String,
    sizeBytes: Long?,
    isFirst: Boolean,
    isLast: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    EntityCard(
        title = name,
        subtitle = sizeBytes?.let(::formatFileSize),
        onClick = onClick,
        onMore = onMore,
        grouped = true,
        isFirst = isFirst,
        isLast = isLast,
        leading = {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(
                    if (sizeBytes == null) MioIconKey.Folder else MioIconKey.File,
                ),
                contentDescription = null,
                modifier = Modifier.size(entryIconSize),
            )
        },
    )
}

fun formatFileSize(bytes: Long): String = com.mine.mio.core.designsystem.format.formatByteSize(bytes)

@Preview(showBackground = true)
@Composable
private fun FileBrowserPreview() {
    MioTheme {
        FileBrowser(
            rootLabel = "技能",
            breadcrumb = listOf("references"),
            entries = listOf("examples" to null, "notes.md" to 512L),
            entryName = { it.first },
            entrySizeBytes = { it.second },
            emptyText = "此文件夹为空",
            onBreadcrumbClick = {},
            onEntryClick = {},
            onEntryMore = {},
            modifier = Modifier.height(240.dp).padding(Dimens.spacingL),
        )
    }
}
