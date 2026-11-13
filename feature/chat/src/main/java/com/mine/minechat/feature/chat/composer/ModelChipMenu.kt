package com.mine.minechat.feature.chat.composer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.BrandIconType
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.EntityIconStyle
import com.mine.minechat.core.designsystem.component.ModelSelectMenu
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.feature.chat.R
import dev.chrisbanes.haze.HazeState

// 模型 chip 私有尺寸（集中声明）
private val modelChipIconSize = 24.dp

// 模型 chip：左下 32dp 透明热区圆（品牌图标，无模型回退通用图标——原样式，无箭头无文字）。
// 单击 → **直接**弹模型选择菜单（2026-11-13 两叉退役：思考入口已在长按配置盒，不再借道 chip）；
// 菜单 focusless：键盘在场不收、浮在输入框上方，返回键由本件 BackHandler 兜「先关菜单」。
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
    var expanded by rememberSaveable { mutableStateOf(false) }
    // 无焦点菜单收不到返回键：开着时由本件兜「先关菜单」（否则返回会直接 pop 聊天页）
    BackHandler(enabled = expanded) { expanded = false }
    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = true },
            modifier = Modifier.size(ComposerDimens.buttonSize),
            shape = CircleShape,
            color = Color.Transparent,
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (modelName.isBlank()) {
                    Icon(
                        imageVector = AppIcons.Settings_Model,
                        contentDescription = stringResource(R.string.chat_select_model),
                        tint = MaterialTheme.colorScheme.onSurface,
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
        }
        ModelSelectMenu(
            models = models,
            currentModelId = currentModelId,
            onSelect = {
                onSelect(it)
                expanded = false
            },
            onDismissRequest = { expanded = false },
            expanded = expanded,
            hazeState = hazeState,
            // 输入态选模型不收键盘（ChatGPT 同款：菜单浮在输入框上方，焦点留在输入框）
            focusless = true,
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ModelChipMenuPreview() {
    MineChatTheme {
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
