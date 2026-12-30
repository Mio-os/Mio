package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.EntityIconStyle
import com.mine.mio.core.designsystem.component.ModelSelectMenu
import com.mine.mio.core.designsystem.component.rememberAppPopoverState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.feature.chat.R
import dev.chrisbanes.haze.HazeState

// 模型 chip 私有尺寸（集中声明）
private val modelChipIconSize = 24.dp

// 模型 chip：左下 32dp 透明热区圆（品牌图标，无模型回退通用图标——原样式，无箭头无文字）。
// 单击 → **直接**弹模型选择菜单（2026-11-13 两叉退役：思考入口已在长按配置盒，不再借道 chip）；
// 二次单击 = 收（AppPopover 的拦截层接住：点锚点落在拦截层上，语义等于 toggle）；
// 菜单无焦点：键盘在场不收、浮在输入框上方，外点/返回键归属由 AppPopover 统一兜。
@Composable
internal fun ModelChipMenu(
    modelName: String,
    models: List<ModelInfo>,
    currentModelId: String,
    onSelect: (String) -> Unit,
    // 采样源：小面积浮层，允许跨窗采样
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
) {
    val popover = rememberAppPopoverState()
    AppPopover(state = popover, modifier = modifier) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(ComposerDimens.buttonSize)
                .clip(MaterialTheme.mioShapes.pill)
                .clickable(role = Role.Button, onClick = popover::toggle),
        ) {
            if (modelName.isBlank()) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.SettingsModel),
                    contentDescription = stringResource(R.string.chat_select_model),
                    tint = MaterialTheme.styleColors.colorScheme.onSurface,
                    modifier = Modifier.size(modelChipIconSize),
                )
            } else {
                EntityIcon(
                    name = modelName,
                    type = BrandIconType.Model,
                    contentDescription = stringResource(R.string.chat_select_model),
                    style = EntityIconStyle(size = modelChipIconSize, contentSize = modelChipIconSize),
                )
            }
        }
        ModelSelectMenu(
            models = models,
            currentModelId = currentModelId,
            onSelect = {
                onSelect(it)
                popover.dismiss()
            },
            onDismissRequest = popover::dismiss,
            expanded = popover.expanded,
            hazeState = hazeState,
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ModelChipMenuPreview() {
    MioTheme {
        Box(Modifier.padding(16.dp).height(64.dp)) {
            ModelChipMenu(
                modelName = "DeepSeek Chat",
                models = listOf(ModelInfo(id = "m1", wireId = "deepseek-chat", name = "DeepSeek Chat", providerId = "p1")),
                currentModelId = "m1",
                onSelect = {},
            )
        }
    }
}
