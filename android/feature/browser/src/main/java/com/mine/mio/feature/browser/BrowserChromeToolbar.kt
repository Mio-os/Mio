package com.mine.mio.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.browser.BrowserTabInfo
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioLinearProgressIndicator
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStroke
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.outlinedTransparentSurface
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val ToolbarButtonSize = 38.dp
private val TabBadgeBorder = 1.6.dp
private val TabBadgePaddingH = 3.dp
private val TabBadgePaddingV = 1.dp

/**
 * 1:1 原生比例 Chrome Android 工具栏（支持顶部/底部位置切换）：
 * 左侧缩窗/后退 + 圆角胶囊 Omnibox（点击原地展开输入）+ Chrome 方框标签计数 [N] + 竖三点菜单 + 2dp 细进度条。
 */
@Composable
internal fun BrowserChromeToolbar(
    state: BrowserPanelState,
    window: BrowserWindowState,
    maximized: Boolean,
    barPosition: BrowserBarPosition,
    onLeftAction: () -> Unit,
    onSubmitUrl: (String) -> Unit,
    onToggleTabs: () -> Unit,
    onToggleOverflow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLoading = state.status == BrowserStatus.Loading && state.progress in 1..99
    val isTop = barPosition == BrowserBarPosition.Top
    val toolbarHeight = if (maximized) BrowserWindowDimens.toolbarHeight else BrowserWindowDimens.floatingToolbarHeight
    val insetMod = when {
        maximized && isTop -> Modifier.statusBarsPadding()
        maximized && !isTop -> Modifier.navigationBarsPadding()
        else -> Modifier
    }

    val toolbarBg = LocalSurfaceEngine.current.cardContainerColor()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .surface(pageCanvasSurface(toolbarBg), RectangleShape),
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.onSurface) {
            Column(Modifier.fillMaxWidth().then(insetMod)) {
                if (!isTop) {
                    ToolbarEdgeLine(isLoading = isLoading, progress = state.progress)
                }
                if (window.editingUrl) {
                    InlineOmniboxEditor(
                        initialUrl = state.url,
                        toolbarHeight = toolbarHeight,
                        onSubmit = { url ->
                            window.editingUrl = false
                            onSubmitUrl(url)
                        },
                        onDismiss = { window.editingUrl = false },
                    )
                } else {
                    ToolbarBrowseRow(
                        state = state,
                        window = window,
                        maximized = maximized,
                        toolbarHeight = toolbarHeight,
                        onLeftAction = onLeftAction,
                        onStartEdit = {
                            window.overflowMenuOpen = false
                            window.topMenuExpanded = false
                            window.targetsSheetOpen = false
                            window.page = BrowserWindowPage.Web
                            window.editingUrl = true
                        },
                        onToggleTabs = onToggleTabs,
                        onToggleOverflow = onToggleOverflow,
                    )
                }
                if (isTop) {
                    ToolbarEdgeLine(isLoading = isLoading, progress = state.progress)
                }
            }
        }
    }
}

@Composable
private fun ToolbarEdgeLine(isLoading: Boolean, progress: Int) {
    if (isLoading) {
        MioLinearProgressIndicator(
            progress = { (progress / 100f).coerceIn(0.05f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(BrowserWindowDimens.progressHeight),
            color = MaterialTheme.styleColors.colorScheme.primary,
            trackColor = MaterialTheme.styleColors.colorScheme.surfaceContainerHighest,
        )
    } else {
        MioDivider(
            thickness = ToolbarDividerThickness,
            color = MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = 0.55f),
        )
    }
}

@Composable
private fun ToolbarBrowseRow(
    state: BrowserPanelState,
    window: BrowserWindowState,
    maximized: Boolean,
    toolbarHeight: androidx.compose.ui.unit.Dp,
    onLeftAction: () -> Unit,
    onStartEdit: () -> Unit,
    onToggleTabs: () -> Unit,
    onToggleOverflow: () -> Unit,
) {
    val tabCount = state.tabs.size.coerceAtLeast(1)
    val displayUrl = formatDisplayAddress(state.url)
    val leftEnabled = maximized || state.canGoBack
    val iconPack = LocalMioIconPack.current
    val pillShape = MaterialTheme.mioShapes.pill
    val leftIcon = iconPack.resolve(if (maximized) MioIconKey.Restore else MioIconKey.Back)
    val leftDesc = stringResource(if (maximized) R.string.browser_window_restore else R.string.browser_back)
    val showFullscreenAiDots = maximized && state.status == BrowserStatus.Working

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(toolbarHeight)
            .padding(horizontal = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs),
    ) {
        MioIconButton(
            onClick = onLeftAction,
            enabled = leftEnabled,
            modifier = Modifier.size(ToolbarButtonSize),
        ) {
            Icon(
                imageVector = leftIcon,
                contentDescription = leftDesc,
                modifier = Modifier.size(BrowserWindowDimens.icon),
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .height(BrowserWindowDimens.omniboxHeight)
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset), pillShape),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(pillShape)
                    .clickable(role = Role.Button, onClick = onStartEdit)
                    .padding(horizontal = MaterialTheme.mioSpacing.m),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                if (showFullscreenAiDots) {
                    SequentialBreathingDots(dotRadius = ToolbarLoadingDotRadius, dotGap = ToolbarLoadingDotGap)
                } else {
                    Icon(
                        imageVector = iconPack.resolve(
                            if (state.url.isNotBlank()) MioIconKey.ToolBrowser else MioIconKey.Search,
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(MaterialTheme.mioIcons.sm),
                        tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = displayUrl.ifBlank { stringResource(R.string.browser_address_hint) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (displayUrl.isNotBlank()) {
                        MaterialTheme.styleColors.colorScheme.onSurface
                    } else {
                        MaterialTheme.styleColors.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        ChromeTabCountButton(
            count = tabCount,
            selected = window.page == BrowserWindowPage.Tabs,
            onClick = onToggleTabs,
        )
        MioIconButton(
            onClick = onToggleOverflow,
            modifier = Modifier.size(ToolbarButtonSize),
        ) {
            Icon(
                imageVector = iconPack.resolve(MioIconKey.MoreVertical),
                contentDescription = stringResource(R.string.browser_more),
                modifier = Modifier.size(BrowserWindowDimens.icon),
                tint = if (window.overflowMenuOpen) {
                    MaterialTheme.styleColors.colorScheme.primary
                } else {
                    MaterialTheme.styleColors.colorScheme.onSurface
                },
            )
        }
    }
}

@Composable
private fun InlineOmniboxEditor(
    initialUrl: String,
    toolbarHeight: androidx.compose.ui.unit.Dp,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val requester = remember { FocusRequester() }
    val draftState = rememberTextFieldState(
        initialText = initialUrl,
        initialSelection = TextRange(0, initialUrl.length),
    )
    val iconPack = LocalMioIconPack.current
    val pillShape = MaterialTheme.mioShapes.pill
    LaunchedEffect(Unit) { requester.requestFocus() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(toolbarHeight)
            .padding(start = Dimens.spacingS, end = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(BrowserWindowDimens.omniboxHeight)
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset), pillShape),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = MaterialTheme.mioSpacing.m, end = MaterialTheme.mioSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                Icon(
                    imageVector = iconPack.resolve(MioIconKey.Search),
                    contentDescription = null,
                    modifier = Modifier.size(MaterialTheme.mioIcons.sm),
                    tint = MaterialTheme.styleColors.colorScheme.primary,
                )
                BasicTextField(
                    state = draftState,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.styleColors.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.styleColors.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go,
                    ),
                    onKeyboardAction = {
                        val trimmed = draftState.text.toString().trim()
                        if (trimmed.isNotEmpty()) onSubmit(trimmed)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(requester),
                    decorator = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (draftState.text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.browser_address_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
                if (draftState.text.isNotEmpty()) {
                    MioIconButton(
                        onClick = { draftState.clearText() },
                        modifier = Modifier.size(ToolbarClearButtonSize),
                    ) {
                        Icon(
                            imageVector = iconPack.resolve(MioIconKey.Close),
                            contentDescription = stringResource(R.string.browser_clear),
                            modifier = Modifier.size(ToolbarClearIconSize),
                            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        MioTextButton(
            onClick = onDismiss,
            contentPadding = PaddingValues(horizontal = Dimens.spacingS, vertical = 0.dp),
            modifier = Modifier.heightIn(min = ToolbarButtonSize),
        ) {
            Text(stringResource(R.string.browser_cancel), style = MaterialTheme.typography.labelLarge)
        }
    }
}

private val ToolbarDividerThickness = 0.5.dp
private val ToolbarLoadingDotRadius = 2.dp
private val ToolbarLoadingDotGap = 2.5.dp
private val ToolbarClearButtonSize = 30.dp
private val ToolbarClearIconSize = 15.dp
private val TabCountMultiDigitFontSize = 10.sp
private val TabCountSingleDigitFontSize = 11.sp

@Composable
private fun ChromeTabCountButton(count: Int, selected: Boolean, onClick: () -> Unit) {
    val desc = stringResource(R.string.browser_tabs_button)
    val engine = LocalSurfaceEngine.current
    val fg = if (selected) {
        engine.badgeContentColor()
    } else {
        MaterialTheme.styleColors.colorScheme.onSurface
    }
    val badgeShape = MaterialTheme.mioShapes.shapeFor(BrowserWindowDimens.tabBadgeCorner)
    val badgeStyle = if (selected) {
        val base = engine.surface(SurfaceSlot.Badge, null)
        base.copy(stroke = base.stroke?.copy(color = fg) ?: SurfaceStroke(TabBadgeBorder, fg))
    } else {
        outlinedTransparentSurface(
            borderColor = fg,
            borderWidth = TabBadgeBorder,
        )
    }
    Box(
        modifier = Modifier
            .size(ToolbarButtonSize)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(
                    minWidth = BrowserWindowDimens.tabBadgeSize,
                    minHeight = BrowserWindowDimens.tabBadgeSize,
                )
                .surface(badgeStyle, badgeShape)
                .padding(horizontal = TabBadgePaddingH, vertical = TabBadgePaddingV),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (count > 99) ":D" else count.toString(),
                style = compactBadgeTextStyle(
                    fontSize = if (count >= 10) TabCountMultiDigitFontSize else TabCountSingleDigitFontSize,
                    color = fg,
                ),
                maxLines = 1,
            )
        }
    }
}

/**
 * 紧凑徽标文字样式（如 Chrome 标签计数方框 `[N]`、站点首字母圆标）：
 * 显式锁定 `lineHeight = fontSize`、`includeFontPadding = false` 与双端裁剪居中，
 * 防止继承默认 `bodyLarge(24.sp)` 行高把数字压贴到小框底部。
 */
internal fun compactBadgeTextStyle(fontSize: TextUnit, color: Color): TextStyle = TextStyle(
    color = color,
    fontSize = fontSize,
    lineHeight = fontSize,
    fontWeight = FontWeight.Bold,
    textAlign = TextAlign.Center,
    fontFeatureSettings = "tnum",
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both,
    ),
)

/** 将完整 URL 格式化为精简的域名与路径（无协议头、无 `www.`、无查询串），纯 JVM 实现便于单测。 */
internal fun formatDisplayAddress(url: String): String {
    val trimmed = url.trim()
    if (trimmed.isBlank()) return ""
    val schemeIdx = trimmed.indexOf("://")
    if (schemeIdx < 0) return trimmed
    val afterScheme = trimmed.substring(schemeIdx + 3)
    if (afterScheme.isBlank()) return trimmed
    val cut = afterScheme.indexOfAny(charArrayOf('?', '#')).let { if (it >= 0) it else afterScheme.length }
    val hostAndPath = afterScheme.substring(0, cut)
    val slashIdx = hostAndPath.indexOf('/')
    val rawHost = (if (slashIdx >= 0) hostAndPath.substring(0, slashIdx) else hostAndPath)
        .substringAfter('@')
        .removePrefix("www.")
    if (rawHost.isBlank()) return trimmed
    val path = if (slashIdx >= 0) hostAndPath.substring(slashIdx).trimEnd('/') else ""
    return if (path.isEmpty()) rawHost else "$rawHost$path"
}

@Preview(showBackground = true)
@Composable
private fun BrowserChromeToolbarPreview() {
    MioTheme {
        val state = BrowserPanelState(
            sessionId = "s1",
            view = null,
            url = "https://github.com/octocat/Hello-World",
            status = BrowserStatus.Working,
            canGoBack = true,
            tabs = listOf(BrowserTabInfo("t1", "https://github.com"), BrowserTabInfo("t2", "https://example.com")),
        )
        val win = BrowserWindowState(BrowserWindowGeometry.initial(BrowserWindowSize(400f, 800f)))
        BrowserChromeToolbar(state, win, maximized = true, barPosition = BrowserBarPosition.Top, {}, {}, {}, {})
    }
}
