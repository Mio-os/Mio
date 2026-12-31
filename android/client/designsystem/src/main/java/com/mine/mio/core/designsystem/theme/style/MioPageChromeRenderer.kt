package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.DefaultVisibleTabs
import com.mine.mio.core.designsystem.icon.MioIconKey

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
 * Page chrome rendering socket owned by `StylePack`.
 * Pure abstract contract — each style pack provides its own native chrome implementation.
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

    @Composable
    fun Scaffold(
        modifier: Modifier = Modifier,
        topBar: @Composable () -> Unit = {},
        bottomBar: @Composable () -> Unit = {},
        snackbarHost: @Composable () -> Unit = {},
        floatingActionButton: @Composable () -> Unit = {},
        floatingActionButtonPosition: FabPosition = FabPosition.End,
        containerColor: Color = Color.Unspecified,
        contentColor: Color = Color.Unspecified,
        contentWindowInsets: WindowInsets? = null,
        content: @Composable (PaddingValues) -> Unit,
    )

    @Composable
    fun ModalNavigationDrawer(
        drawerContent: @Composable () -> Unit,
        modifier: Modifier = Modifier,
        drawerState: DrawerState? = null,
        gesturesEnabled: Boolean = true,
        scrimColor: Color = Color.Unspecified,
        content: @Composable () -> Unit,
    )

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun TopAppBar(
        title: @Composable () -> Unit,
        modifier: Modifier = Modifier,
        navigationIcon: @Composable () -> Unit = {},
        actions: @Composable RowScope.() -> Unit = {},
        expandedHeight: Dp = TopAppBarDefaults.TopAppBarExpandedHeight,
        windowInsets: WindowInsets? = null,
        colors: TopAppBarColors? = null,
        scrollBehavior: TopAppBarScrollBehavior? = null,
    )
}
