package com.mine.mio.feature.chat.message.parts

import androidx.a2ui.compose.runtime.A2uiComponentScope
import androidx.a2ui.compose.runtime.A2uiComponentState
import androidx.a2ui.compose.runtime.observeA2uiComponentState
import androidx.a2ui.compose.ui.A2uiComponent
import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.mioTween

// [Mio patch] Tabs 渲染器（2026-11-14）——唯一自研 catalog 组件，替换官方 MaterialA2uiBasicCatalogV1Tabs。
// 换掉的理由只有一条（官方 alpha02 反汇编实证）：官方 Tabs 用**固定** PrimaryTabRow（TabRowWithSubcomposeImpl）
// 把卡片可用宽**等分给每个 tab**，再叠标题 maxLines=1 + softWrap=false + TextOverflow.Ellipsis ⇒
// 窄卡里 5 个 tab 每格只剩 ~45dp，标题全被砍成「…」。本渲染器只换容器：PrimaryScrollableTabRow
// （每个 tab 取自然宽、总宽超出即**横向拖动**），标题仍单行（tab 语义要求横排）但不再被等分挤扁；
// 面板内容（Text/Column）照旧往下无限延伸——纵向不受影响。
// ⚠ 官方不用 `MaterialA2uiDefaults`/`a2uiAccessibility`（Kotlin internal，跨模块不可用）：三态占位、
// 转场与无障碍在此自绘，与官方观感对齐但不共享实现。
// 淘汰条件：官方把 Tabs 渲染器改成可滚动（或 catalog 暴露滚动开关）⇒ 整文件删除 + 撤 basicCatalog 那一行。

// Tab 项顶角圆角（官方 TabItemModifier 同位：topStart/topEnd 12dp 裁切，随 StyleKit 曲率切换）
private val TabItemTopCorner = 12.dp
// 面板顶边距（官方 TabContainerModifier 同位：top 16dp）
private val TabPanelTopPadding = 16.dp
// 子组件加载占位高（官方 TabLoadingModifier 同位：height 120dp）
private val TabLoadingHeight = 120.dp
// 三态转场时长（官方的 transitionSpec 是 internal，此处按 Material 常规值给同量级淡入淡出）
private const val TabTransitionMillis = 220

internal object MioA2uiTabs : A2uiBasicCatalogV1.Tabs {

    @Composable
    override fun A2uiComponentScope.TypedContent(
        tabs: List<A2uiBasicCatalogV1.Tabs.Tab>,
        accessibility: A2uiBasicCatalogV1.AccessibilityAttributes?,
        modifier: Modifier,
    ) {
        if (tabs.isEmpty()) return
        // 选中态跨重组/回屏保值；tabs 变短（updateComponents 换面）时钳回末位——越界即 IndexOutOfBounds
        var selected by rememberSaveable { mutableIntStateOf(0) }
        val index = a2uiTabIndex(selected, tabs.size)
        if (index != selected) selected = index
        Column(modifier = modifier.accessibilityModifier(accessibility)) {
            A2uiTabStrip(tabs = tabs, selected = index, onSelect = { selected = it })
            A2uiTabPanel(tab = tabs[index])
        }
    }

    // 面板：观察当前 tab 的子组件状态并渲染（三态；转场对齐官方「切 tab/换类型才动画」语义）
    @Composable
    private fun A2uiComponentScope.A2uiTabPanel(tab: A2uiBasicCatalogV1.Tabs.Tab) {
        val state = observeA2uiComponentState(tab.childId)
        val tabFadeSpec = mioTween<Float>(TabTransitionMillis)
        AnimatedContent(
            targetState = state,
            transitionSpec = { fadeIn(tabFadeSpec) togetherWith fadeOut(tabFadeSpec) },
            contentKey = { tabContentKey(tab, it) },
            modifier = Modifier.fillMaxWidth().padding(top = TabPanelTopPadding),
            label = "TabContentTransition",
        ) { current ->
            when (current) {
                is A2uiComponentState.Success -> A2uiComponent(current.component)
                is A2uiComponentState.Error -> A2uiTabError(current.exception.message)
                else -> A2uiTabLoading()
            }
        }
    }
}

// 选中下标钳制（纯函数，JVM 可测）：空表返回 0（调用方已挡空表），越界钳到末位
internal fun a2uiTabIndex(raw: Int, size: Int): Int = if (size <= 0) 0 else raw.coerceIn(0, size - 1)

// 标题带：可滚动 TabRow——每 tab 自然宽（不小于 Material 最小格宽），总宽超卡片即横向拖动。
// edgePadding = 0：与卡内正文左缘对齐（默认 52dp 边距会在窄卡里平白吃掉一个 tab 的位置）。
@Composable
private fun A2uiTabStrip(
    tabs: List<A2uiBasicCatalogV1.Tabs.Tab>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    val tabShape = MaterialTheme.mioShapes.shapeFor(
        topStart = TabItemTopCorner,
        topEnd = TabItemTopCorner,
        bottomEnd = 0.dp,
        bottomStart = 0.dp,
    )
    PrimaryScrollableTabRow(
        selectedTabIndex = selected,
        scrollState = rememberScrollState(),
        edgePadding = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        tabs.forEachIndexed { index, tab ->
            Tab(
                selected = index == selected,
                onClick = { onSelect(index) },
                modifier = Modifier.clip(tabShape),
                text = { A2uiTabTitle(tab.title) },
            )
        }
    }
}

// 标题单行（tab 必须横排的语义）——但不再被等分宽挤，长标题由格宽自然撑开、整条横滑
@Composable
private fun A2uiTabTitle(title: String) {
    Text(
        text = title,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.titleSmall,
    )
}

// 加载占位（官方 LoadingIndicator 同位：定高居中转圈，避免卡片高度塌陷抖动）
@Composable
private fun A2uiTabLoading() {
    Box(
        modifier = Modifier.fillMaxWidth().height(TabLoadingHeight),
        contentAlignment = Alignment.Center,
    ) {
        MioCircularProgressIndicator(modifier = Modifier.height(MaterialTheme.mioIcons.lg))
    }
}

// 子组件错误占位（官方 ErrorFallback 同位：红字错误说明，不吞不静默）
@Composable
private fun A2uiTabError(message: String?) {
    Text(
        text = message ?: "内容加载失败",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.fillMaxWidth().padding(vertical = MaterialTheme.mioSpacing.s),
    )
}

// 无障碍描述（官方 a2uiAccessibility 同位；该函数 internal，此处按语义自绘只读描述）
internal fun Modifier.accessibilityModifier(
    attributes: A2uiBasicCatalogV1.AccessibilityAttributes?,
): Modifier {
    if (attributes == null) return this
    val desc = listOfNotNull(
        attributes.label?.takeIf { it.isNotBlank() },
        attributes.description?.takeIf { it.isNotBlank() },
    ).joinToString(". ")
    return if (desc.isEmpty()) this else semantics { contentDescription = desc }
}

// 转场身份键（官方照抄）：三态各自定键，Success 再按「tab + 子组件类型」细分——
// 切 tab 走转场动画，同 tab 内 updateComponents 换同名组件不重放入场动画
private fun tabContentKey(tab: A2uiBasicCatalogV1.Tabs.Tab, state: A2uiComponentState): Any = when (state) {
    is A2uiComponentState.Loading -> "loading"
    is A2uiComponentState.Error -> "error"
    is A2uiComponentState.Success -> tab.childId to state.component.type
}

@Preview(showBackground = true)
@Composable
private fun A2uiTabStripPreview() {
    MaterialTheme {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            A2uiTabStrip(
                tabs = listOf("人设", "性格", "场景", "开场白", "示例").map {
                    A2uiBasicCatalogV1.Tabs.Tab(it, childId = it)
                },
                selected = 0,
                onSelect = {},
            )
        }
    }
}
