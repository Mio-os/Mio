package com.mine.mio.core.editor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.editor.R
import com.mine.mio.core.editor.doc.EditorDocument
import com.mine.mio.core.editor.format.FileKind

// 高级文本编辑器页面本体（公共件：认识"文本"，不认识任何业务实体）。
//
// 骨架 = 公共 SettingsPage（collapsible = false）：状态栏 inset / IME inset / SurfaceContainer 底色 /
// 材质系统配方全部由骨架承担——编辑器自己手搭 Column 会漏掉这四样（曾全漏，用户报三处）。
//
// 渲染模型 = 分块虚拟化：LazyColumn 里每块是一个独立 BasicTextField，
// 屏幕外的块不组合 ⇒ 排版成本恒等于可见区，与文件大小、与格式都无关。
// 这是大文件可编辑的数学基础（BasicTextField 自身不做布局虚拟化）。
@Composable
fun AdvancedEditorPage(
    state: AdvancedEditorUiState,
    onBack: () -> Unit,
    onSave: (() -> Unit)?,
    onCommitBlock: (fromLine: Int, toLine: Int, text: String) -> Unit,
    onSnackbarConsumed: () -> Unit = {},
    extraTopBarActions: @Composable RowScope.() -> Unit = {},
) {
    val snackbar = rememberAppSnackbarState()
    val listState = rememberLazyListState()
    val tip = state.snackbar
    // 弹一次即上报消费：state.snackbar 是状态字段，不清掉会在后续每次重组时反复弹同一条
    LaunchedEffect(tip) {
        if (tip != null) {
            snackbar.show(tip)
            onSnackbarConsumed()
        }
    }

    // 脏态返回必须拦住问一句：块内每次输入都已回灌文档，静默退出 = 用户改动直接蒸发。
    // 顶栏返回键与系统返回（手势/返回键）共用这一道闸，两条路径都不能绕过。
    var confirmDiscard by remember { mutableStateOf(false) }
    val requestBack = { if (state.dirty) confirmDiscard = true else onBack() }

    // 系统返回键/手势返回：仅栈顶页激活拦截，dirty 时先弹确认，避免转场期旧页抢拦手势
    BackHandler(enabled = state.dirty && LocalNavForeground.current) { confirmDiscard = true }

    SettingsPage(
        title = state.title,
        onBack = requestBack,
        // 编辑器要「边滚边保存」，顶栏必须恒定居顶（M3 pinned）
        collapsible = false,
        // 分块列表自己滚，骨架不再套一层整页滚动（那会把 LazyColumn 压成无限高度）
        contentScrollable = false,
        topBarActions = {
            extraTopBarActions()
            EditorTopBarActions(
                readOnly = state.readOnly,
                canSave = state.canSave,
                saving = state.saving,
                onSave = onSave,
            )
        },
    ) {
        // 单个子项：骨架的 spacedBy 只在多子项间插缝，单子项为零缝
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                com.mine.mio.core.designsystem.component.LoadableContent(
                    loaded = !state.loading || state.document != null,
                    modifier = Modifier.fillMaxSize(),
                    placeholder = { EditorHint(stringResource(R.string.editor_loading)) },
                ) {
                    when {
                        state.errorText != null -> EditorHint(state.errorText)
                        state.document == null -> EditorHint(stringResource(R.string.editor_empty))
                        else -> EditorBlocks(state = state, listState = listState, onCommitBlock = onCommitBlock)
                    }
                }
            }
            EditorStatusBar(state = state)
        }
    }

    if (confirmDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.editor_discard_title),
            message = stringResource(R.string.editor_discard_message, state.title),
            confirmLabel = stringResource(R.string.editor_discard_confirm),
            confirmColor = MaterialTheme.styleColors.colorScheme.error,
            onDismiss = { confirmDiscard = false },
            onConfirm = {
                confirmDiscard = false
                onBack()
            },
        )
    }
}

// 顶栏动作区：只留保存（只读 / 无修改 / 保存中都不给按）
@Composable
private fun RowScope.EditorTopBarActions(
    readOnly: Boolean,
    canSave: Boolean,
    saving: Boolean,
    onSave: (() -> Unit)?,
) {
    if (readOnly) {
        Text(
            text = stringResource(R.string.editor_readonly),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Dimens.spacingXs),
        )
    }
    if (onSave != null && !readOnly) {
        MioTextButton(onClick = onSave, enabled = canSave) {
            Text(
                text = if (saving) {
                    stringResource(R.string.editor_saving)
                } else {
                    stringResource(R.string.editor_save)
                },
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

// 分块虚拟列表：只有可见块被组合与排版；点击末块下方空白区自动聚焦末块并将光标置于文末，满块跨行平滑移交焦点。
@Composable
private fun EditorBlocks(
    state: AdvancedEditorUiState,
    listState: LazyListState,
    onCommitBlock: (Int, Int, String) -> Unit,
) {
    val doc = state.document ?: return
    // 订阅 Snapshot 修订号：跨 40 行新增块时立即触发 LazyColumn 增项，避免新块迟迟不渲染。
    @Suppress("UNUSED_VARIABLE")
    val revision = doc.revision
    val blockCount = doc.blockCount
    val textStyle = editorTextStyle(
        monospace = state.kind.monospace,
        fontSizeSp = if (state.kind.monospace) 13f else 15f,
    )
    var focusRequest by remember(doc) { mutableStateOf<BlockFocusRequest?>(null) }
    var focusSeq by remember(doc) { mutableIntStateOf(0) }
    LaunchedEffect(doc, focusRequest?.id) {
        val req = focusRequest ?: return@LaunchedEffect
        val count = doc.blockCount
        if (count <= 0) return@LaunchedEffect
        val target = req.block.coerceIn(0, count - 1)
        val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == target }
        if (!visible) {
            listState.scrollToItem(target)
        }
    }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(top = LocalSettingsTabsTopInset.current),
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(doc, state.readOnly) {
                detectTapGestures {
                    if (!state.readOnly && doc.blockCount > 0) {
                        focusRequest = BlockFocusRequest(
                            block = doc.blockCount - 1,
                            offset = Int.MAX_VALUE,
                            id = ++focusSeq,
                        )
                    }
                }
            },
    ) {
        items(count = blockCount, key = { it }) { block ->
            EditableBlock(
                document = doc,
                block = block,
                textStyle = textStyle,
                readOnly = state.readOnly,
                focusRequest = focusRequest?.takeIf { it.block == block },
                onFocusConsumed = { consumedId ->
                    if (focusRequest?.id == consumedId) focusRequest = null
                },
                onHandoffFocus = { targetBlock, localOffset ->
                    focusRequest = BlockFocusRequest(
                        block = targetBlock,
                        offset = localOffset,
                        id = ++focusSeq,
                    )
                },
                onCommit = onCommitBlock,
            )
        }
    }
}

// 编辑和只读文本页共用的加载、空内容与错误提示。
@Composable
internal fun EditorHint(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}

// 底部状态栏：行数 · 字符数 · 编码 · 只读原因
@Composable
private fun EditorStatusBar(state: AdvancedEditorUiState) {
    MioDivider(color = MaterialTheme.styleColors.colorScheme.outline.copy(alpha = 0.2f))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingXs),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Dimens.spacingM),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${state.lineCount} 行 · ${state.charCount} 字符",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.tertiary,
        )
        if (!state.readOnly) {
            Text(
                text = state.encodingName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.tertiary,
            )
        }
        // 只读原因必须对用户可见：不能静默变只读
        state.readOnlyReason?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.tertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AdvancedEditorPagePreview() {
    MioTheme {
        AdvancedEditorPage(
            state = AdvancedEditorUiState(
                loading = false,
                document = EditorDocument.of("第一行\n第二行\n第三行"),
                title = "notes.md",
                kind = FileKind.Markdown,
            ),
            onBack = {},
            onSave = {},
            onCommitBlock = { _, _, _ -> },
        )
    }
}
