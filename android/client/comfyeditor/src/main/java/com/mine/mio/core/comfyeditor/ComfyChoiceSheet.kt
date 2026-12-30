package com.mine.mio.core.comfyeditor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors

private val ChoiceOptionPadV = 11.dp

private val ChoiceFieldCorner = 12.dp
private val ChoiceFieldMinHeight = 44.dp
private val ChoiceChevronSize = 16.dp
private val ChoiceCheckSize = 18.dp
private val ChoiceOptionCorner = 10.dp
private val ChoiceListMaxHeight = 360.dp
private val InlineChoiceListMaxHeight = 220.dp
private const val SearchThreshold = 8
private const val ChoiceExpandTransitionMillis = 180

// 行内枚举选择触发器：胶囊/卡片风格显示当前值；页面级打开底部选项单，已处于底抽屉内时（inlineExpand = true）原地展开避免模态套模态。
@Composable
internal fun ComfyChoiceField(
    label: String,
    value: String,
    choices: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    inlineExpand: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.styleColors.colorScheme
    val shape = MaterialTheme.mioShapes.shapeFor(ChoiceFieldCorner)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = ChoiceFieldMinHeight)
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset), shape),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = ChoiceFieldMinHeight)
                    .clip(shape)
                    .clickable(role = Role.Button) { open = if (inlineExpand) !open else true }
                    .padding(horizontal = MaterialTheme.mioSpacing.m, vertical = MaterialTheme.mioSpacing.compact),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Text(
                    text = value.ifBlank { "请选择 $label" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (value.isBlank()) MaterialTheme.textColors.tertiary else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
                    contentDescription = null,
                    tint = MaterialTheme.textColors.secondary,
                    modifier = Modifier.size(ChoiceChevronSize),
                )
            }
        }
        if (inlineExpand) {
            val instant = LocalReducedMotion.current ||
                LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
            AnimatedVisibility(
                visible = open,
                enter = if (instant) {
                    EnterTransition.None
                } else {
                    expandVertically(mioTween(ChoiceExpandTransitionMillis)) + fadeIn(mioTween(ChoiceExpandTransitionMillis))
                },
                exit = if (instant) {
                    ExitTransition.None
                } else {
                    shrinkVertically(mioTween(ChoiceExpandTransitionMillis)) + fadeOut(mioTween(ChoiceExpandTransitionMillis))
                },
            ) {
                ComfyChoiceListBody(
                    selected = value,
                    choices = choices,
                    maxListHeight = InlineChoiceListMaxHeight,
                    onSelect = { chosen ->
                        onSelect(chosen)
                        open = false
                    },
                )
            }
        }
    }
    if (!inlineExpand && open) {
        ComfyChoicePickerSheet(
            title = label,
            selected = value,
            choices = choices,
            onSelect = { chosen ->
                onSelect(chosen)
                open = false
            },
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun ComfyChoiceListBody(
    selected: String,
    choices: List<String>,
    maxListHeight: androidx.compose.ui.unit.Dp,
    onSelect: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(choices, query) {
        val q = query.trim()
        if (q.isEmpty()) choices else choices.filter { it.contains(q, ignoreCase = true) }
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        if (choices.size >= SearchThreshold) {
            EditorTextField(
                label = null,
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索选项",
            )
        }
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(vertical = Dimens.spacingL), contentAlignment = Alignment.Center) {
                EmptyStateHint(text = "暂无")
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = maxListHeight),
                contentPadding = PaddingValues(vertical = Dimens.spacingXs),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                items(filtered, key = { it }) { item ->
                    ChoiceOptionRow(text = item, selected = item == selected, onClick = { onSelect(item) })
                }
            }
        }
    }
}

@Composable
private fun ComfyChoicePickerSheet(
    title: String,
    selected: String,
    choices: List<String>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    MioModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.pageSideInset)
                .padding(bottom = Dimens.pageBottomInset),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            ComfyChoiceListBody(
                selected = selected,
                choices = choices,
                maxListHeight = ChoiceListMaxHeight,
                onSelect = onSelect,
            )
        }
    }
}

@Composable
private fun ChoiceOptionRow(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.styleColors.colorScheme
    val selectedFg = LocalMioStyleKit.current.controlRenderer.selectedCardContentColor()
    val shape = MaterialTheme.mioShapes.shapeFor(ChoiceOptionCorner)
    val style = LocalSurfaceEngine.current.surface(
        if (selected) SurfaceSlot.CardSelected else SurfaceSlot.Card,
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(style, shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .clickable(role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = MaterialTheme.mioSpacing.m, vertical = ChoiceOptionPadV),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) selectedFg else colors.onSurface,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                    contentDescription = null,
                    tint = selectedFg,
                    modifier = Modifier.size(ChoiceCheckSize),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ComfyChoiceFieldPreview() {
    MioTheme {
        Box(Modifier.padding(Dimens.pageSideInset)) {
            ComfyChoiceField(
                label = "采样器",
                value = "euler_ancestral_cfg_pp",
                choices = listOf("euler", "euler_ancestral_cfg_pp", "dpmpp_2m"),
                onSelect = {},
            )
        }
    }
}
