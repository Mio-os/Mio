package com.mine.minechat.core.designsystem.component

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ModelInfo
import dev.chrisbanes.haze.HazeState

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

// 模型选择锚定菜单：**照助手切换器的行式**——左头像、右名称，无卡片壳、无标签行、无搜索框。
// 提供商 = 分区：段头是「提供商图标 + 名称」缩进 12dp，其下模型行缩进 24dp（靠间距表达归属，不用分隔线）。
// 当前模型 = 名称主色 + 行尾小对勾（低亮，不做整行高亮底）。
//
// 宿主契约：**必须挂在 `AppPopover` 下**（锚点浮层收口件）——开合状态、拦截层、返回键归属全在那边，
// 本件只负责面板外观与条目排布。
//
// ⚠ 列表不得用 LazyColumn：M3 DropdownMenu 内容挂 `Modifier.width(IntrinsicSize.Max)` 会索取固有宽度，
// SubcomposeLayout 答不出 ⇒ 开窗即崩（2026-11-06 真机两次）。普通 Column 可答，条目量级几十，不虚拟化。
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
    // 分组键 = providerId（重名提供商不合并）；组内顺序沿用入参顺序
    val grouped = remember(models) { models.groupBy { it.providerId } }
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)

    // 页面水平居中（2026-11-13 用户令：不再跟随锚点左对齐）：零尺寸探针与 DropdownMenu 同父，
    // 读「锚点父盒」在窗内的左缘（DropdownMenu 即以该父盒为锚），offset 把菜单中心推到窗口中心；
    // 垂直不动，仍由锚点上方/下方自动翻面。
    val density = LocalDensity.current
    val windowWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    var anchorLeftPx by remember { mutableStateOf(0f) }
    Box(
        modifier = Modifier
            .size(0.dp)
            .onGloballyPositioned { coords ->
                anchorLeftPx = coords.parentCoordinates?.boundsInWindow()?.left ?: 0f
            },
    )
    val centerOffsetX = with(density) {
        ((windowWidthPx - ModelMenuWidth.toPx()) / 2f - anchorLeftPx).toDp()
    }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        offset = DpOffset(centerOffsetX, 0.dp),
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        // 无焦点：不抢窗口焦点、不收键盘、不断焦点链（全局浮层口径，2026-11-13）。
        // 外点关闭与返回键归属一并交给宿主 `AppPopover` 的拦截层/BackHandler——
        // focusless 窗口收不到 ACTION_OUTSIDE，Popup 自带判定在这里恒不触发，故显式关掉防双入口。
        properties = PopupProperties(
            focusable = false,
            dismissOnClickOutside = false,
            dismissOnBackPress = false,
        ),
    ) {
        Column(
            modifier = Modifier
                .width(ModelMenuWidth)
                .heightIn(max = ModelMenuMaxHeight)
                .surface(surfaceStyle, RoundedCornerShape(ModelMenuCorner), hazeState)
                .verticalScroll(rememberScrollState()),
        ) {
            grouped.entries.forEachIndexed { index, entry ->
                ProviderSectionHeader(
                    providerName = entry.value.first().providerName,
                    isFirst = index == 0,
                )
                entry.value.forEach { model ->
                    ModelMenuRow(
                        model = model,
                        selected = model.id == currentModelId,
                        onClick = { onSelect(model.id) },
                        onLongClick = if (model.id == currentModelId) onDeselect else null,
                    )
                }
            }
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
        Spacer(Modifier.width(8.dp))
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
        Text(
            text = model.name,
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) MaterialTheme.textColors.link else MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = AppIcons.Settings_Check,
                contentDescription = stringResource(R.string.model_select_current),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(ModelSelectedCheckSize),
            )
        }
    }
}