package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.AdvancedTopLevelPage
import com.mine.mio.core.designsystem.component.DefaultVisibleTabs
import com.mine.mio.core.designsystem.component.FloatingSettingsPage
import com.mine.mio.core.designsystem.component.FloatingSettingsTabsPage
import com.mine.mio.core.designsystem.component.SimpleSettingsPage
import com.mine.mio.core.designsystem.component.SimpleSettingsTabsPage
import com.mine.mio.core.designsystem.component.SimpleTopLevelPage
import com.mine.mio.core.designsystem.component.floatingBarSurfaceStyle
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens

@Immutable
data class MioHomeNavTabItem(
    val id: String,
    val iconKey: MioIconKey,
    val contentDescription: String,
    val testTag: String,
    val onClick: () -> Unit,
)

@Immutable
data class MioHomeNavCenterAction(
    val iconKey: MioIconKey,
    val contentDescription: String,
    val testTag: String,
    val onClick: () -> Unit,
)

/**
 * Page chrome rendering socket owned by `MioStyleKit`.
 * Delegates top-level / settings / tabbed scaffolds and home bottom bar rendering to the active kit.
 */
@Immutable
interface MioPageChromeRenderer {
    @Composable
    fun SettingsPage(
        title: String,
        onBack: () -> Unit,
        bottomBar: (@Composable () -> Unit)? = null,
        topBarActions: @Composable RowScope.() -> Unit = {},
        contentScrollable: Boolean = true,
        collapsible: Boolean = true,
        content: @Composable ColumnScope.() -> Unit,
    )

    @Composable
    fun SettingsTabsPage(
        title: String,
        onBack: () -> Unit,
        tabs: List<String>? = null,
        selectedTab: Int = 0,
        onTabSelect: (Int) -> Unit = {},
        topBarActions: @Composable RowScope.() -> Unit = {},
        bottomBarLeading: (@Composable () -> Unit)? = null,
        bottomBarTrailing: (@Composable () -> Unit)? = null,
        maxVisibleTabs: Int = DefaultVisibleTabs,
        contentSwipeEnabled: Boolean = true,
        content: @Composable ColumnScope.(Int) -> Unit,
    )

    @Composable
    fun TopLevelPage(
        title: String,
        bottomOverlayInset: Dp = 0.dp,
        modifier: Modifier = Modifier,
        topBarActions: @Composable RowScope.() -> Unit = {},
        contentScrollable: Boolean = true,
        collapsible: Boolean = true,
        applyHorizontalPadding: Boolean = true,
        content: @Composable ColumnScope.(topInset: Dp, bottomInset: Dp) -> Unit,
    )

    @Composable
    fun HomeBottomBar(
        tabs: List<MioHomeNavTabItem>,
        selectedTabIndex: Int,
        centerAction: MioHomeNavCenterAction,
        pagerPosition: (() -> Float)? = null,
        glassBackdrop: Backdrop? = null,
        modifier: Modifier = Modifier,
        defaultContent: @Composable () -> Unit,
    )

    @Composable
    fun floatingNavChromeModifier(
        shape: Shape,
        glassBackdrop: Backdrop?,
    ): Modifier
}

/**
 * 可继承的页面壳体委派基类：自定义 [StylePack]（如 [LiquidGlassPageChromeRenderer] 或第三方包）
 * 只需覆写关心的单槽方法（如 `HomeBottomBar`），其余页面壳体自动转发至 [delegate]，
 * 避免 Kotlin Compose 编译器对 `@Composable` 接口 `by` 委派的限制。
 */
@Immutable
open class DelegatingPageChromeRenderer(
    private val delegate: MioPageChromeRenderer = FloatingPageChromeRenderer,
) : MioPageChromeRenderer {
    @Composable
    override fun SettingsPage(
        title: String,
        onBack: () -> Unit,
        bottomBar: (@Composable () -> Unit)?,
        topBarActions: @Composable RowScope.() -> Unit,
        contentScrollable: Boolean,
        collapsible: Boolean,
        content: @Composable ColumnScope.() -> Unit,
    ) = delegate.SettingsPage(
        title = title,
        onBack = onBack,
        bottomBar = bottomBar,
        topBarActions = topBarActions,
        contentScrollable = contentScrollable,
        collapsible = collapsible,
        content = content,
    )

    @Composable
    override fun SettingsTabsPage(
        title: String,
        onBack: () -> Unit,
        tabs: List<String>?,
        selectedTab: Int,
        onTabSelect: (Int) -> Unit,
        topBarActions: @Composable RowScope.() -> Unit,
        bottomBarLeading: (@Composable () -> Unit)?,
        bottomBarTrailing: (@Composable () -> Unit)?,
        maxVisibleTabs: Int,
        contentSwipeEnabled: Boolean,
        content: @Composable ColumnScope.(Int) -> Unit,
    ) = delegate.SettingsTabsPage(
        title = title,
        onBack = onBack,
        tabs = tabs,
        selectedTab = selectedTab,
        onTabSelect = onTabSelect,
        topBarActions = topBarActions,
        bottomBarLeading = bottomBarLeading,
        bottomBarTrailing = bottomBarTrailing,
        maxVisibleTabs = maxVisibleTabs,
        contentSwipeEnabled = contentSwipeEnabled,
        content = content,
    )

    @Composable
    override fun TopLevelPage(
        title: String,
        bottomOverlayInset: Dp,
        modifier: Modifier,
        topBarActions: @Composable RowScope.() -> Unit,
        contentScrollable: Boolean,
        collapsible: Boolean,
        applyHorizontalPadding: Boolean,
        content: @Composable ColumnScope.(topInset: Dp, bottomInset: Dp) -> Unit,
    ) = delegate.TopLevelPage(
        title = title,
        bottomOverlayInset = bottomOverlayInset,
        modifier = modifier,
        topBarActions = topBarActions,
        contentScrollable = contentScrollable,
        collapsible = collapsible,
        applyHorizontalPadding = applyHorizontalPadding,
        content = content,
    )

    @Composable
    override fun HomeBottomBar(
        tabs: List<MioHomeNavTabItem>,
        selectedTabIndex: Int,
        centerAction: MioHomeNavCenterAction,
        pagerPosition: (() -> Float)?,
        glassBackdrop: Backdrop?,
        modifier: Modifier,
        defaultContent: @Composable () -> Unit,
    ) = delegate.HomeBottomBar(
        tabs = tabs,
        selectedTabIndex = selectedTabIndex,
        centerAction = centerAction,
        pagerPosition = pagerPosition,
        glassBackdrop = glassBackdrop,
        modifier = modifier,
        defaultContent = defaultContent,
    )

    @Composable
    override fun floatingNavChromeModifier(
        shape: Shape,
        glassBackdrop: Backdrop?,
    ): Modifier = delegate.floatingNavChromeModifier(shape = shape, glassBackdrop = glassBackdrop)
}

object ClassicPageChromeRenderer : MioPageChromeRenderer {
    @Composable
    override fun SettingsPage(
        title: String,
        onBack: () -> Unit,
        bottomBar: (@Composable () -> Unit)?,
        topBarActions: @Composable RowScope.() -> Unit,
        contentScrollable: Boolean,
        collapsible: Boolean,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        SimpleSettingsPage(
            title = title,
            onBack = onBack,
            bottomBar = bottomBar,
            topBarActions = topBarActions,
            contentScrollable = contentScrollable,
            collapsible = collapsible,
            content = content,
        )
    }

    @Composable
    override fun SettingsTabsPage(
        title: String,
        onBack: () -> Unit,
        tabs: List<String>?,
        selectedTab: Int,
        onTabSelect: (Int) -> Unit,
        topBarActions: @Composable RowScope.() -> Unit,
        bottomBarLeading: (@Composable () -> Unit)?,
        bottomBarTrailing: (@Composable () -> Unit)?,
        maxVisibleTabs: Int,
        contentSwipeEnabled: Boolean,
        content: @Composable ColumnScope.(Int) -> Unit,
    ) {
        SimpleSettingsTabsPage(
            title = title,
            onBack = onBack,
            tabs = tabs,
            selectedTab = selectedTab,
            onTabSelect = onTabSelect,
            topBarActions = topBarActions,
            bottomBarLeading = bottomBarLeading,
            bottomBarTrailing = bottomBarTrailing,
            maxVisibleTabs = maxVisibleTabs,
            contentSwipeEnabled = contentSwipeEnabled,
            content = content,
        )
    }

    @Composable
    override fun TopLevelPage(
        title: String,
        bottomOverlayInset: Dp,
        modifier: Modifier,
        topBarActions: @Composable RowScope.() -> Unit,
        contentScrollable: Boolean,
        collapsible: Boolean,
        applyHorizontalPadding: Boolean,
        content: @Composable ColumnScope.(topInset: Dp, bottomInset: Dp) -> Unit,
    ) {
        SimpleTopLevelPage(
            title = title,
            totalBottomInset = bottomOverlayInset + Dimens.pageBottomInset,
            modifier = modifier,
            topBarActions = topBarActions,
            contentScrollable = contentScrollable,
            collapsible = collapsible,
            applyHorizontalPadding = applyHorizontalPadding,
            content = content,
        )
    }

    @Composable
    override fun HomeBottomBar(
        tabs: List<MioHomeNavTabItem>,
        selectedTabIndex: Int,
        centerAction: MioHomeNavCenterAction,
        pagerPosition: (() -> Float)?,
        glassBackdrop: Backdrop?,
        modifier: Modifier,
        defaultContent: @Composable () -> Unit,
    ) {
        Box(modifier = modifier) {
            defaultContent()
        }
    }

    @Composable
    override fun floatingNavChromeModifier(
        shape: Shape,
        glassBackdrop: Backdrop?,
    ): Modifier = Modifier.surface(floatingBarSurfaceStyle(LocalSurfaceEngine.current), shape)
}

object FloatingPageChromeRenderer : MioPageChromeRenderer {
    @Composable
    override fun SettingsPage(
        title: String,
        onBack: () -> Unit,
        bottomBar: (@Composable () -> Unit)?,
        topBarActions: @Composable RowScope.() -> Unit,
        contentScrollable: Boolean,
        collapsible: Boolean,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        FloatingSettingsPage(
            title = title,
            onBack = onBack,
            bottomBar = bottomBar,
            topBarActions = topBarActions,
            contentScrollable = contentScrollable,
            collapsible = collapsible,
            content = content,
        )
    }

    @Composable
    override fun SettingsTabsPage(
        title: String,
        onBack: () -> Unit,
        tabs: List<String>?,
        selectedTab: Int,
        onTabSelect: (Int) -> Unit,
        topBarActions: @Composable RowScope.() -> Unit,
        bottomBarLeading: (@Composable () -> Unit)?,
        bottomBarTrailing: (@Composable () -> Unit)?,
        maxVisibleTabs: Int,
        contentSwipeEnabled: Boolean,
        content: @Composable ColumnScope.(Int) -> Unit,
    ) {
        FloatingSettingsTabsPage(
            title = title,
            onBack = onBack,
            tabs = tabs,
            selectedTab = selectedTab,
            onTabSelect = onTabSelect,
            topBarActions = topBarActions,
            bottomBarLeading = bottomBarLeading,
            bottomBarTrailing = bottomBarTrailing,
            maxVisibleTabs = maxVisibleTabs,
            contentSwipeEnabled = contentSwipeEnabled,
            content = content,
        )
    }

    @Composable
    override fun TopLevelPage(
        title: String,
        bottomOverlayInset: Dp,
        modifier: Modifier,
        topBarActions: @Composable RowScope.() -> Unit,
        contentScrollable: Boolean,
        collapsible: Boolean,
        applyHorizontalPadding: Boolean,
        content: @Composable ColumnScope.(topInset: Dp, bottomInset: Dp) -> Unit,
    ) {
        AdvancedTopLevelPage(
            title = title,
            totalBottomInset = bottomOverlayInset + Dimens.pageBottomInset,
            modifier = modifier,
            topBarActions = topBarActions,
            contentScrollable = contentScrollable,
            collapsible = collapsible,
            applyHorizontalPadding = applyHorizontalPadding,
            content = content,
        )
    }

    @Composable
    override fun HomeBottomBar(
        tabs: List<MioHomeNavTabItem>,
        selectedTabIndex: Int,
        centerAction: MioHomeNavCenterAction,
        pagerPosition: (() -> Float)?,
        glassBackdrop: Backdrop?,
        modifier: Modifier,
        defaultContent: @Composable () -> Unit,
    ) {
        Box(modifier = modifier) {
            defaultContent()
        }
    }

    @Composable
    override fun floatingNavChromeModifier(
        shape: Shape,
        glassBackdrop: Backdrop?,
    ): Modifier = Modifier.surface(floatingBarSurfaceStyle(LocalSurfaceEngine.current), shape)
}
