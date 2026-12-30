package com.mine.mio.core.designsystem.component

import androidx.collection.intListOf
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ModelInfo
import dev.chrisbanes.haze.HazeState
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.styleColors

// 模型锚定菜单私有尺寸（集中声明）
private val ModelMenuWidth = 320.dp
private val ModelMenuMaxHeight = 420.dp
// 与输入框/其它菜单同族圆角
private val ModelMenuCorner = 20.dp
private val ModelMenuTopPadding = 8.dp
// 提供商分区之间的呼吸（不是分隔线：靠间距表达层级）
private val ModelSectionGap = 12.dp
// 分区缩进：段头 12dp、其下模型行 24dp —— 一倍差表达「模型属于该提供商」
private val ProviderHeaderIndent = 12.dp
private val ModelRowIndent = 24.dp
private val RowEndPadding = 12.dp
private val ProviderIconSize = 16.dp
private val ProviderHeaderBottomPadding = 4.dp
private val ModelRowVerticalPadding = 7.dp
private val ModelRowIconGap = 12.dp
private val ModelSelectedCheckSize = 16.dp
private val ModelMenuEmptyVerticalPadding = 16.dp
private const val LazyListThreshold = 20

private sealed interface ModelMenuItem {
    val key: String

    data class Header(
        val providerId: String,
        val providerName: String,
        val isFirst: Boolean,
    ) : ModelMenuItem {
        override val key: String get() = "header:$providerId"
    }

    data class Row(
        val model: ModelInfo,
        override val key: String,
    ) : ModelMenuItem
}

// 水平坐标取弹窗系统实际测量的窗口和菜单宽度。纵向仍先试锚点下方，再试上方。
@OptIn(ExperimentalMaterial3Api::class)
private val CenteredModelMenuPosition = MenuAnchorPosition.Custom(
    xCandidates = { intListOf((windowSize.width - menuSize.width) / 2) },
    yCandidates = { intListOf(anchorBounds.bottom, anchorBounds.top - menuSize.height) },
)

// 模型选择锚定菜单：**照助手切换器的行式**——左头像、右名称，无卡片壳、无标签行、无搜索框。
// 提供商 = 分区：段头是「提供商图标 + 名称」缩进 12dp，其下模型行缩进 24dp（靠间距表达归属，不用分隔线）。
// 当前模型 = 名称主色 + 行尾小对勾（低亮，不做整行高亮底）。
//
// 宿主契约：**必须挂在 `AppPopover` 下**（锚点浮层收口件）——开合状态、拦截层、返回键归属全在那边，
// 本件只负责面板外观与条目排布。
//
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSelectMenu(
    models: List<ModelInfo>,
    currentModelId: String,
    onSelect: (String) -> Unit,
    onDismissRequest: () -> Unit,
    expanded: Boolean = true,
    // 非空时当前模型行支持长按 = 解绑（压缩模型入口用）
    onDeselect: (() -> Unit)? = null,
    // 表面与触发盒同族：采样源（玻璃开 = 毛玻璃，关 = 颗粒 + 发丝描边；小面积浮层跨窗采样）
    hazeState: HazeState? = null,
) {
    // 分组键 = providerId（重名提供商不合并）；组内顺序沿用入参顺序，扁平化供紧凑 Column 与大列表 LazyColumn 共用
    val menuItems = remember(models) {
        buildList {
            val seenKeys = HashSet<String>(models.size)
            var rowIndex = 0
            models.groupBy { it.providerId }.entries.forEachIndexed { groupIndex, entry ->
                val groupModels = entry.value
                add(
                    ModelMenuItem.Header(
                        providerId = entry.key,
                        providerName = groupModels.first().providerName,
                        isFirst = groupIndex == 0,
                    ),
                )
                groupModels.forEach { model ->
                    val baseKey = if (model.id.isNotBlank()) {
                        "model:${model.id}"
                    } else {
                        "model:${model.providerId}:${model.wireId}"
                    }
                    val uniqueKey = if (seenKeys.add(baseKey)) baseKey else "$baseKey#$rowIndex"
                    rowIndex++
                    add(ModelMenuItem.Row(model = model, key = uniqueKey))
                }
            }
        }
    }
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)

    val positionProvider = MenuDefaults.rememberDropdownMenuPopupPositionProvider(
        dropdownMenuAnchorPosition = CenteredModelMenuPosition,
    )
    val winWidthPx = LocalWindowInfo.current.containerSize.width
    val menuWidth = if (winWidthPx > 0) {
        with(LocalDensity.current) {
            val availableWidth = (winWidthPx.toDp() - Dimens.pageSideInset * 2)
                .coerceAtLeast(Dimens.touchTargetMin)
            ModelMenuWidth.coerceAtMost(availableWidth)
        }
    } else {
        ModelMenuWidth
    }
    if (!LocalNavForeground.current) return
    DropdownMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        popupPositionProvider = positionProvider,
        // 无焦点：不抢窗口焦点、不收键盘、不断焦点链（全局浮层口径，2026-11-13）。
        // 外点关闭与返回键归属一并交给宿主 `AppPopover` 的拦截层/BackHandler——
        // focusless 窗口收不到 ACTION_OUTSIDE，Popup 自带判定在这里恒不触发，故显式关掉防双入口。
        properties = PopupProperties(
            focusable = false,
            dismissOnClickOutside = false,
            dismissOnBackPress = false,
        ),
    ) {
        val shadowPad = computeDialogOuterShadowPadding(surfaceStyle.outerShadows)
        val menuShape = com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit.current.shapes.shapeFor(ModelMenuCorner)
        Box(modifier = Modifier.padding(shadowPad)) {
            if (menuItems.size > LazyListThreshold) {
                // DropdownMenuPopup 内层 Column 挂 IntrinsicSize.Max，会对子节点询问 maxIntrinsicWidth/Height；
                // > 20 项时列表高度必然超过 ModelMenuMaxHeight，使用固定 size(menuWidth, ModelMenuMaxHeight)
                // 可让外层 SizeNode 直接短路固有尺寸查询，避免下探到 LazyColumn(SubcomposeLayout) 抛异常。
                LazyColumn(
                    modifier = Modifier
                        .size(width = menuWidth, height = ModelMenuMaxHeight)
                        .surface(
                            surfaceStyle,
                            menuShape,
                            hazeState,
                        )
                        .clip(menuShape),
                ) {
                    items(
                        items = menuItems,
                        key = { it.key },
                        contentType = { item ->
                            when (item) {
                                is ModelMenuItem.Header -> "header"
                                is ModelMenuItem.Row -> "row"
                            }
                        },
                    ) { item ->
                        ModelMenuItemContent(
                            item = item,
                            currentModelId = currentModelId,
                            onSelect = onSelect,
                            onDeselect = onDeselect,
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .width(menuWidth)
                        .heightIn(max = ModelMenuMaxHeight)
                        .surface(
                            surfaceStyle,
                            menuShape,
                            hazeState,
                        )
                        .clip(menuShape)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (menuItems.isEmpty()) {
                        EmptyStateHint(
                            text = stringResource(R.string.common_empty),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = ModelMenuEmptyVerticalPadding),
                            scrollable = false,
                        )
                    } else {
                        menuItems.forEach { item ->
                            ModelMenuItemContent(
                                item = item,
                                currentModelId = currentModelId,
                                onSelect = onSelect,
                                onDeselect = onDeselect,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelMenuItemContent(
    item: ModelMenuItem,
    currentModelId: String,
    onSelect: (String) -> Unit,
    onDeselect: (() -> Unit)?,
) {
    when (item) {
        is ModelMenuItem.Header -> ProviderSectionHeader(
            providerName = item.providerName,
            isFirst = item.isFirst,
        )
        is ModelMenuItem.Row -> {
            val model = item.model
            ModelMenuRow(
                model = model,
                selected = model.id == currentModelId,
                onClick = { onSelect(model.id) },
                onLongClick = if (model.id == currentModelId) onDeselect else null,
            )
        }
    }
}

// 分区段头：提供商图标 + 名称，缩进小于其下模型行（层级靠缩进差表达）
@Composable
private fun ProviderSectionHeader(providerName: String, isFirst: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = ProviderHeaderIndent,
                end = RowEndPadding,
                top = if (isFirst) ModelMenuTopPadding else ModelSectionGap,
                bottom = ProviderHeaderBottomPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EntityIcon(
            name = providerName,
            type = BrandIconType.Provider,
            style = EntityIconStyle(size = ProviderIconSize, contentSize = ProviderIconSize),
        )
        Spacer(Modifier.width(MaterialTheme.mioSpacing.s))
        Text(
            text = providerName,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.textColors.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// 模型行：左品牌头像 + 右名称；选中 = 主色文字 + 行尾小对勾（低亮）
@Composable
private fun ModelMenuRow(
    model: ModelInfo,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val rowModifier = Modifier
        .fillMaxWidth()
        .then(
            if (onLongClick != null) {
                Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
            } else {
                Modifier.clickable(onClick = onClick)
            },
        )
        .padding(
            start = ModelRowIndent,
            end = RowEndPadding,
            top = ModelRowVerticalPadding,
            bottom = ModelRowVerticalPadding,
        )
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 品牌 logo 匹配用 wire 名（"gpt-4o"），id 已是 UUID 无品牌信息
        EntityIcon(name = model.wireId, type = BrandIconType.Model)
        Spacer(Modifier.width(ModelRowIconGap))
        ScrollableSingleLineText(
            text = model.name,
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) MaterialTheme.textColors.link else MaterialTheme.textColors.primary,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                contentDescription = stringResource(R.string.model_select_current),
                tint = MaterialTheme.styleColors.colorScheme.primary,
                modifier = Modifier.size(ModelSelectedCheckSize),
            )
        }
    }
}