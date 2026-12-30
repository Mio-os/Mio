package com.mine.mio.feature.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.dataTrackSurface
import com.mine.mio.core.designsystem.theme.style.mediaScrimSurface
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.coroutines.delay

private const val ChromeFeedbackTransitionMillis = 180
private val ChromeBannerDotSize = 7.dp
private val ChromeBannerDividerHeight = 12.dp
private val ChromeToastPadH = 14.dp
private val ChromeToastPadV = 7.dp

private const val LockPillDurationMs = 1800L
private const val CopyToastDurationMs = 1400L

/**
 * 方案 1A 网页防撞触锁判定：
 * 仅在 AI 正在操控且用户未接管、未进入「点选网页元素」时拦截网页区点击；窗口拖动/缩放/工具栏/菜单始终自由可用。
 */
internal fun isAiWebTouchLocked(status: BrowserStatus, manual: Boolean, picking: Boolean): Boolean =
    status == BrowserStatus.Working && !manual && !picking

/**
 * 浏览器内层 1:1 Chrome 外壳：
 * - 工具栏、菜单、双列标签页、AI 元素抽屉与防撞轻提示全部按原生 1:1 屏幕 dp 渲染，永不被缩成蚂蚁字；
 * - 仅网页 `BrowserViewport` 在小窗态按逻辑宽度等比缩放，避免窄窗重排抖动；
 * - 地址栏默认顶部，可在竖三点菜单一键切换到底部。
 */
@Composable
internal fun BrowserWindowContent(
    state: BrowserPanelState,
    window: BrowserWindowState,
    actions: BrowserWindowActions,
    host: BrowserWindowSize,
    logicalViewport: BrowserWindowSize,
    visible: Boolean,
    onToggleMaximize: () -> Unit,
    onMinimize: () -> Unit,
) {
    val context = LocalContext.current
    val maximized = window.geometry.mode == BrowserWindowMode.Maximized
    val barPosition = window.barPosition
    val aiTouchLocked = isAiWebTouchLocked(state.status, state.manual, state.picking)
    val showWeb = visible && window.page == BrowserWindowPage.Web && state.url.isNotBlank()

    var lockTapSeq by remember { mutableIntStateOf(0) }
    var showLockPill by remember { mutableStateOf(false) }
    var copySeq by remember { mutableIntStateOf(0) }
    var showCopyToast by remember { mutableStateOf(false) }

    LaunchedEffect(aiTouchLocked) {
        if (!aiTouchLocked) showLockPill = false
    }
    LaunchedEffect(lockTapSeq) {
        if (lockTapSeq > 0 && aiTouchLocked) {
            showLockPill = true
            delay(LockPillDurationMs)
            showLockPill = false
        }
    }
    LaunchedEffect(copySeq) {
        if (copySeq > 0) {
            showCopyToast = true
            delay(CopyToastDurationMs)
            showCopyToast = false
        }
    }

    val renderToolbar: @Composable () -> Unit = {
        BrowserChromeToolbar(
            state = state,
            window = window,
            maximized = maximized,
            barPosition = barPosition,
            onLeftAction = {
                if (maximized) onToggleMaximize() else actions.onBack()
            },
            onSubmitUrl = { url ->
                window.page = BrowserWindowPage.Web
                actions.onNavigate(url)
            },
            onToggleTabs = {
                if (window.page != BrowserWindowPage.Tabs) actions.onCaptureThumbnail()
                window.togglePage(BrowserWindowPage.Tabs)
            },
            onToggleOverflow = {
                window.topMenuExpanded = false
                window.editingUrl = false
                window.targetsSheetOpen = false
                window.overflowMenuOpen = !window.overflowMenuOpen
            },
        )
    }

    val engine = LocalSurfaceEngine.current
    val pageBg = engine.pageCanvasColor()
    val crownColor = if (barPosition == BrowserBarPosition.Top) {
        engine.cardContainerColor()
    } else {
        pageBg
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .surface(pageCanvasSurface(pageBg), RectangleShape),
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.onSurface) {
            Column(Modifier.fillMaxSize()) {
                if (!maximized) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(BrowserWindowDimens.topCrownHeight)
                            .surface(pageCanvasSurface(crownColor), RectangleShape),
                    )
                }
                if (barPosition == BrowserBarPosition.Top) renderToolbar()

                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                    val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                    if (maximized) {
                        BrowserViewport(state.view, interactive = showWeb, modifier = Modifier.fillMaxSize())
                    } else {
                        val logicalW = maxOf(boxW, logicalViewport.width)
                        val webScale = (boxW / logicalW).coerceIn(0.2f, 1f)
                        val logicalH = (boxH / webScale).coerceAtLeast(1f)
                        BrowserScaledLayout(
                            viewport = BrowserWindowSize(logicalW, logicalH),
                            scale = webScale,
                            visible = showWeb,
                        ) {
                            BrowserViewport(state.view, interactive = showWeb, modifier = Modifier.fillMaxSize())
                        }
                    }

                    if (window.page == BrowserWindowPage.Web && state.url.isBlank()) {
                        BrowserBlankTab(onOpenAddress = { window.editingUrl = true })
                    }

                    if (showWeb && aiTouchLocked) {
                        AiWebTouchShield(onBlockedTap = { lockTapSeq += 1 })
                    }

                    if (window.editingUrl) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .surface(
                                    mediaScrimSurface(MaterialTheme.styleColors.colorScheme.scrim.copy(alpha = 0.16f)),
                                    RectangleShape,
                                )
                                .clickable(remember { MutableInteractionSource() }, indication = null) {
                                    window.editingUrl = false
                                },
                        )
                    }

                    if (window.page == BrowserWindowPage.Tabs) {
                        BrowserTabSwitcher(
                            tabs = state.tabs,
                            tabPreviews = state.tabPreviews,
                            activeTabId = state.activeTabId,
                            onSelectTab = { id ->
                                actions.onSwitchTab(id)
                                window.page = BrowserWindowPage.Web
                            },
                            onCloseTab = actions.onCloseTab,
                            onNewTab = {
                                actions.onNewTab()
                                window.page = BrowserWindowPage.Web
                            },
                            onDone = { window.page = BrowserWindowPage.Web },
                        )
                    }

                    if (window.targetsSheetOpen) {
                        BrowserTargetsSheet(
                            snapshot = state.snapshot,
                            onSelect = { id ->
                                window.targetsSheetOpen = false
                                actions.onSelect(id)
                            },
                            onDismiss = { window.targetsSheetOpen = false },
                        )
                    }

                    if (window.overflowMenuOpen) {
                        BrowserOverflowMenu(
                            state = state,
                            window = window,
                            actions = actions,
                            maximized = maximized,
                            barPosition = barPosition,
                            host = host,
                            onCopyUrl = {
                                if (state.url.isNotBlank()) {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("url", state.url))
                                    copySeq += 1
                                }
                            },
                            onToggleMaximize = onToggleMaximize,
                            onMinimize = onMinimize,
                            onToggleBarPosition = {
                                window.barPosition = if (barPosition == BrowserBarPosition.Top) {
                                    BrowserBarPosition.Bottom
                                } else {
                                    BrowserBarPosition.Top
                                }
                            },
                            onOpenTargets = {
                                window.page = BrowserWindowPage.Web
                                window.targetsSheetOpen = true
                            },
                            onDismiss = { window.overflowMenuOpen = false },
                        )
                    }

                    AiTouchLockFeedbackPill(
                        visible = showLockPill && aiTouchLocked && !window.overflowMenuOpen && window.page == BrowserWindowPage.Web,
                        onTakeOver = {
                            showLockPill = false
                            actions.onTakeOver()
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = Dimens.spacingM),
                    )

                    CopyToastPill(
                        visible = showCopyToast && !showLockPill,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = Dimens.spacingM),
                    )
                }

                if (barPosition == BrowserBarPosition.Bottom) renderToolbar()
            }
        }
    }
}

@Composable
private fun AiWebTouchShield(onBlockedTap: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    onBlockedTap()
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            },
    )
}

@Composable
private fun AiTouchLockFeedbackPill(
    visible: Boolean,
    onTakeOver: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val instant = LocalReducedMotion.current || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val pillShape = MaterialTheme.mioShapes.pill
    AnimatedVisibility(
        visible = visible,
        enter = if (instant) {
            EnterTransition.None
        } else {
            fadeIn(mioTween(ChromeFeedbackTransitionMillis)) +
                slideInVertically(mioTween(ChromeFeedbackTransitionMillis)) { it / 2 }
        },
        exit = if (instant) {
            ExitTransition.None
        } else {
            fadeOut(mioTween(ChromeFeedbackTransitionMillis)) +
                slideOutVertically(mioTween(ChromeFeedbackTransitionMillis)) { it / 2 }
        },
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier.surface(
                LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar, null),
                pillShape,
                hazeState = null,
            ),
        ) {
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .padding(
                        start = MaterialTheme.mioSpacing.m,
                        end = MaterialTheme.mioSpacing.sm,
                        top = MaterialTheme.mioSpacing.sm,
                        bottom = MaterialTheme.mioSpacing.sm,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
            ) {
                Box(
                    modifier = Modifier
                        .size(ChromeBannerDotSize)
                        .surface(dataTrackSurface(MaterialTheme.styleColors.colorScheme.primary), pillShape),
                )
                Text(
                    text = stringResource(R.string.browser_ai_locked_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.styleColors.colorScheme.onSurface,
                )
                Spacer(
                    modifier = Modifier
                        .width(MaterialTheme.mioBorders.hairline)
                        .height(ChromeBannerDividerHeight)
                        .surface(
                            dataTrackSurface(MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                            RectangleShape,
                        ),
                )
                Text(
                    text = stringResource(R.string.browser_ai_locked_takeover),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.styleColors.colorScheme.primary,
                    modifier = Modifier
                        .clickable(role = Role.Button, onClick = onTakeOver)
                        .padding(horizontal = MaterialTheme.mioSpacing.sm, vertical = MaterialTheme.mioSpacing.xxs),
                )
            }
        }
    }
}

@Composable
private fun CopyToastPill(visible: Boolean, modifier: Modifier = Modifier) {
    val instant = LocalReducedMotion.current || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val pillShape = MaterialTheme.mioShapes.pill
    AnimatedVisibility(
        visible = visible,
        enter = if (instant) EnterTransition.None else fadeIn(mioTween(ChromeFeedbackTransitionMillis)),
        exit = if (instant) ExitTransition.None else fadeOut(mioTween(ChromeFeedbackTransitionMillis)),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier.surface(
                LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar, null),
                pillShape,
                hazeState = null,
            ),
        ) {
            Text(
                text = stringResource(R.string.browser_copied_url),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.styleColors.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = ChromeToastPadH, vertical = ChromeToastPadV),
            )
        }
    }
}

internal fun browserStatusLabel(status: BrowserStatus): Int = when (status) {
    BrowserStatus.Loading -> R.string.browser_loading
    BrowserStatus.Ready -> R.string.browser_ready
    BrowserStatus.Working -> R.string.browser_working
    BrowserStatus.NeedsVisiblePage -> R.string.browser_needs_visible
    BrowserStatus.Manual -> R.string.browser_manual
    BrowserStatus.Unavailable -> R.string.browser_unavailable
    BrowserStatus.Failed -> R.string.browser_failed
    BrowserStatus.RendererGone -> R.string.browser_renderer_gone
}
