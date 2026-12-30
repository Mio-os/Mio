package com.mine.mio.feature.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.Assistant
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import org.koin.androidx.compose.koinViewModel

// 备用开场白子页：每条一张卡片，添加入口在顶栏「+」，即时 upsert。
// fallback = 角色卡页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
@Composable
fun AssistantAltGreetingsScreen(
    assistantId: String,
    fallback: Assistant? = null,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    // 首帧兜底（先于 collect）：校验 id 一致后快照组合期一次种进 VM
    remember(viewModel, assistantId, fallback) {
        fallback?.takeIf { it.id == assistantId }?.let(viewModel::seed)
        true
    }
    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(viewModel) {
        viewModel.errors.collect { message ->
            snackbarState.show(message, AppSnackbarType.Error)
        }
    }
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    var deleteIndex by remember { mutableStateOf<Int?>(null) }
    val a = assistant
    SettingsPage(
        title = stringResource(R.string.card_alternate_greetings),
        onBack = onBack,
        topBarActions = {
            MioIconButton(onClick = { viewModel.onAddAlternateGreeting() }) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                    contentDescription = stringResource(R.string.card_greetings_add),
                )
            }
        },
        // 空态双轴居中；非空整页滚动
        contentScrollable = a?.alternateGreetings?.isNotEmpty() == true,
    ) {
        if (a != null) {
            if (a.alternateGreetings.isEmpty()) {
                EmptyStateHint(
                    text = stringResource(R.string.card_greetings_empty),
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                a.alternateGreetings.forEachIndexed { index, text ->
                    GreetingCard(
                        index = index,
                        text = text,
                        onTextChange = { viewModel.onAlternateGreetingChange(index, it) },
                        onDelete = { deleteIndex = index },
                    )
                }
            }
        }
    }

    // 删除确认
    GreetingDeleteDialog(
        index = deleteIndex,
        onDelete = { viewModel.onDeleteAlternateGreeting(it) },
        onDismiss = { deleteIndex = null },
    )
}

// 删除确认对话框：index 为 null 不渲染；确认即删除该条并关闭。
@Composable
private fun GreetingDeleteDialog(
    index: Int?,
    onDelete: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    index?.let { i ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.card_greetings_delete_title),
            message = stringResource(R.string.card_greetings_delete_confirm, i + 1),
            onConfirm = {
                onDelete(i)
                onDismiss()
            },
            onDismiss = onDismiss,
        )
    }
}

// 单条备用开场白卡片：标题 + 多行输入 + 删除按钮。
@Composable
private fun GreetingCard(
    index: Int,
    text: String,
    onTextChange: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val shapes = LocalMioStyleKit.current.shapes
    val cardShape = shapes.shapeFor(shapes.mediumCorner)
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(cardStyle, cardShape),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.card_greetings_item_label, index + 1),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.weight(1f))
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Delete),
                    contentDescription = stringResource(R.string.card_greetings_delete),
                    tint = MaterialTheme.styleColors.colorScheme.error,
                    modifier = Modifier
                        .size(Dimens.iconMedium)
                        .clickable(onClick = onDelete),
                )
            }
            EditorTextField(
                label = null,
                value = text,
                onValueChange = onTextChange,
                minLines = 3,
                maxLines = 8,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun GreetingCardPreview() {
    MioTheme {
        GreetingCard(
            index = 0,
            text = "「你终于来了。」她抬起头，放下手中的书。",
            onTextChange = {},
            onDelete = {},
        )
    }
}
