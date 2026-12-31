package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Modality

// 模型行卡（B 类纯业务模板）：100% 委托 A 类 `EntityCard`，自身零样式、零圆角、零表面与零硬编码尺寸。
@Composable
fun ModelCard(
    model: ModelInfo,
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    isFirst: Boolean = true,
    isLast: Boolean = true,
    modifier: Modifier = Modifier,
) {
    EntityCard(
        title = model.name,
        subtitle = modelSubtitleText(model),
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        leading = { EntityIcon(name = model.wireId, type = BrandIconType.Model) },
        trailing = trailing,
        onMore = if (trailing == null) onOpenSettings else null,
        moreContentDescription = if (trailing == null && onOpenSettings != null) {
            stringResource(R.string.model_card_settings)
        } else {
            null
        },
        selected = selected,
        grouped = true,
        isFirst = isFirst,
        isLast = isLast,
        scrollableTitle = true,
    )
}

@Composable
private fun modelSubtitleText(model: ModelInfo): String {
    val type = modelTypeLabel(model.type)
    if (model.type != ModelType.CHAT) return type
    val text = stringResource(R.string.model_modality_text)
    val image = stringResource(R.string.model_modality_image)
    val modalities = buildString {
        if (Modality.TEXT in model.inputModalities) append(text)
        if (Modality.IMAGE in model.inputModalities) {
            if (isNotEmpty()) append("、")
            append(image)
        }
    }
    return if (modalities.isEmpty()) type else "$type · $modalities"
}

@Preview(showBackground = true)
@Composable
private fun ModelCardPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(MaterialTheme.mioSpacing.l),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioShapes.groupItemSpacing),
        ) {
            ModelCard(
                model = ModelInfo(
                    id = "m1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p1", providerName = "OpenAI",
                    inputModalities = setOf(Modality.TEXT, Modality.IMAGE),
                ),
                selected = true,
                onClick = {},
                isFirst = true,
                isLast = false,
            )
            ModelCard(
                model = ModelInfo(id = "m2", wireId = "o1", name = "o1", providerId = "p1", providerName = "OpenAI"),
                onClick = {},
                onLongClick = {},
                onOpenSettings = {},
                isFirst = false,
                isLast = false,
            )
            ModelCard(
                model = ModelInfo(id = "m3", wireId = "text-embedding-3", name = "text-embedding-3-large", providerId = "p1", providerName = "OpenAI", type = ModelType.EMBEDDING),
                onClick = {},
                isFirst = false,
                isLast = true,
            )
        }
    }
}
