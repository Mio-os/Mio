package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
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

// 模型 chip 私有尺寸（集中声明）
private val modelChipIconSize = 20.dp
private val modelChipNameMaxWidth = 120.dp
private val modelChipChevronSize = 14.dp
private val modelChipCorner = 16.dp
private val modelChipGap = 4.dp

// 模型 chip：左下「品牌图标 + 模型名 + 下箭头」，点开 = 锚定模型菜单（搜索/分组/管理尾行）。
// 菜单开合由本件自持；选中经 onSelect 上行（写回口径归宿主）。
@Composable
internal fun ModelChipMenu(
    modelName: String,
    models: List<ModelInfo>,
    currentModelId: String,
    onSelect: (String) -> Unit,
    onManageModels: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier = modifier) {
        Surface(
            onClick = { open = true },
            modifier = Modifier.height(ComposerDimens.buttonSize),
            shape = RoundedCornerShape(modelChipCorner),
            color = Color.Transparent,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = modelChipGap),
            ) {
                ModelChipIdentity(modelName = modelName)
                Text(
                    text = modelName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = modelChipGap)
                        .widthIn(max = modelChipNameMaxWidth),
                )
                Icon(
                    imageVector = AppIcons.Chevron_Right,
                    contentDescription = stringResource(R.string.chat_select_model),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(start = modelChipGap)
                        .size(modelChipChevronSize)
                        .rotate(90f),
                )
            }
        }
        ModelSelectMenu(
            models = models,
            currentModelId = currentModelId,
            onSelect = {
                onSelect(it)
                open = false
            },
            onDismissRequest = { open = false },
            expanded = open,
            footer = {
                DropdownMenuItem(
                    text = {
                        Text(text = stringResource(R.string.chat_model_menu_manage))
                    },
                    onClick = {
                        onManageModels()
                        open = false
                    },
                )
            },
        )
    }
}

// chip 左端身份：有模型名 = 品牌图标；无模型 = 通用模型图标兜底。
@Composable
private fun ModelChipIdentity(modelName: String) {
    if (modelName.isBlank()) {
        Icon(
            imageVector = AppIcons.Settings_Model,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(modelChipIconSize),
        )
    } else {
        EntityIcon(
            name = modelName,
            type = BrandIconType.Model,
            contentDescription = null,
            style = EntityIconStyle(size = modelChipIconSize, contentSize = modelChipIconSize),
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ModelChipMenuPreview() {
    MineChatTheme {
        Box(Modifier.padding(16.dp)) {
            ModelChipMenu(
                modelName = "DeepSeek Chat",
                models = listOf(ModelInfo(id = "m1", wireId = "deepseek-chat", name = "DeepSeek Chat", providerId = "p1")),
                currentModelId = "m1",
                onSelect = {},
                onManageModels = {},
            )
        }
    }
}
